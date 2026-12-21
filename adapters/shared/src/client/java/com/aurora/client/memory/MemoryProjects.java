package com.aurora.client.memory;

import com.aurora.client.adapter.NativeUi;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.minecraft.client.Minecraft;

/** Client-owned project picker. Only immutable snapshots cross the Memory worker queue. */
final class MemoryProjects {
    private MemoryProjects() {}
    private static final MemoryProject.Store STORE = new MemoryProject.Store(MemoryClips.directory());
    private static List<MemoryProject> library = List.of();
    private static boolean busy, loaded;
    private static int project, shot;
    private static long revision;
    private static String error;

    static long revision() { return revision; }
    static boolean busy() { return busy; }
    static boolean ready() { return loaded && !busy; }
    static MemoryProject selected() { return library.isEmpty() ? null : library.get(project); }
    static int index() { return shot; }
    static String label() {
        if (busy) return "Working…";
        if (error != null) return error;
        if (selected() == null) return "No projects yet";
        String name = com.aurora.client.util.StreamerMode.hideOtherNames() ? "Project" : selected().name();
        return (project + 1) + "/" + library.size() + "  " + name;
    }

    static String shotLabel() {
        if (selected() == null) return "Create a project from this clip";
        var cut = selected().cuts().get(shot);
        String name = com.aurora.client.util.StreamerMode.hideOtherNames() ? "Clip"
                : cut.file().substring(0, cut.file().length() - MemoryClipFile.EXTENSION.length());
        return "Shot " + (shot + 1) + "/" + selected().cuts().size() + "  " + name;
    }

    static void load() {
        if (busy || loaded && error == null) return;
        busy = true;
        CompletableFuture.supplyAsync(() -> {
            try { return STORE.load(); }
            catch (IOException e) { throw new CompletionException(e); }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((result, failure) -> {
            busy = false;
            loaded = failure == null;
            error = loaded ? null : "Cannot read projects. Retry";
            if (loaded) {
                library = result;
                project = Math.min(project, Math.max(0, library.size() - 1));
                shot = 0;
            }
            revision++;
        }, Minecraft.getInstance());
    }

    static void nextProject() {
        if (error != null) { load(); return; }
        if (!ready() || library.isEmpty()) return;
        project = (project + 1) % library.size();
        shot = 0;
    }

    static void nextShot() {
        if (ready() && selected() != null) shot = (shot + 1) % selected().cuts().size();
    }

    private static MemoryProject.Cut capture(MemoryViewer.Session s) {
        return new MemoryProject.Cut(s.file.getFileName().toString(), s.meta.recordedAt().toString(),
                s.meta.protocolVersion(), s.meta.startMs(), s.meta.durationMs(), s.positionFromStart(),
                s.mode.name(), (int) Math.round(s.playback.selectedSpeed() * 100), s.lensFov, s.lensRoll,
                s.targetId, s.edits.toJson(), s.reel.selection());
    }

    static void create(MemoryViewer.Session s, String name) {
        if (!ready() || s != MemoryViewer.session()) return;
        if (name.isBlank() || name.length() > 48 || name.chars().anyMatch(Character::isISOControl)
                || library.stream().anyMatch(p -> p.name().equalsIgnoreCase(name.strip()))) {
            MemoryNotices.editorStatus("Choose a new project name");
            return;
        }
        var copy = new ArrayList<>(library);
        copy.add(new MemoryProject(name, List.of(capture(s))));
        save(copy, copy.size() - 1, 0, null);
    }

    static void append(MemoryViewer.Session s) {
        if (!ready() || selected() == null) return;
        if (selected().cuts().size() >= 100) {
            MemoryNotices.editorStatus("Project full. Start a new project");
            return;
        }
        change(selected().append(capture(s)), selected().cuts().size());
    }

    static void move(int delta) {
        if (ready() && selected() != null && shot + delta >= 0 && shot + delta < selected().cuts().size())
            change(selected().move(shot, shot + delta), shot + delta);
    }

    static void remove() {
        if (!ready() || selected() == null) return;
        if (selected().cuts().size() == 1) {
            var copy = new ArrayList<>(library);
            copy.remove(project);
            save(copy, 0, 0, null);
        } else change(selected().remove(shot), Math.min(shot, selected().cuts().size() - 2));
    }

    static void update(MemoryViewer.Session s) {
        if (s.visit == null || !ready()) return;
        int owner = library.indexOf(s.visit.project);
        if (owner < 0) {
            MemoryNotices.editorStatus("Project changed. Add this shot again");
            return;
        }
        var copy = new ArrayList<>(library);
        copy.set(owner, s.visit.project.update(s.visit.index, capture(s)));
        save(copy, owner, s.visit.index, s);
    }

    private static void change(MemoryProject next, int index) {
        var copy = new ArrayList<>(library);
        copy.set(project, next);
        save(copy, project, index, null);
    }

    private static void save(List<MemoryProject> copy, int next, int index, MemoryViewer.Session editing) {
        var snapshot = List.copyOf(copy);
        long edit = editing == null ? 0 : editing.projectEdit;
        busy = true;
        revision++;
        CompletableFuture.runAsync(() -> {
            try { STORE.save(snapshot); }
            catch (IOException e) { throw new CompletionException(e); }
        }, MemoryRecorder.IO_WORKER).whenCompleteAsync((ignored, failure) -> {
            busy = false;
            revision++;
            if (failure != null) {
                error = "Save failed. Reload projects";
                loaded = false;
                MemoryNotices.record("Project not saved. Check projects.json and disk space");
                return;
            }
            library = snapshot;
            project = next;
            shot = index;
            if (editing != null) {
                editing.visit = new Visit(selected(), index, Action.EDIT, null);
                editing.savedEdit = edit;
                if (editing == MemoryViewer.session() && editing.projectEdit == edit)
                    MemoryNotices.editorStatus("Shot saved");
            } else {
                // A reorder retains each immutable shot object, even if two shots
                // have identical contents. Keep the editor on that exact shot.
                var session = MemoryViewer.session();
                if (session != null && session.visit != null && !session.playingProject) {
                    var opened = session.visit.cut();
                    for (var item : library) {
                        if (!item.name().equals(session.visit.project.name())) continue;
                        for (int i = 0; i < item.cuts().size(); i++) {
                            if (item.cuts().get(i) == opened)
                                session.visit = new Visit(item, i, Action.EDIT, null);
                        }
                    }
                }
            }
            MemoryNotices.record("Projects saved");
        }, Minecraft.getInstance());
    }

    enum Action { EDIT, PLAY, EXPORT }
    record Visit(MemoryProject project, int index, Action action, MemoryProjectMovie movie) {
        MemoryProject.Cut cut() { return project.cuts().get(index); }
        void advance(Minecraft mc, MemoryViewer.Session s) {
            if (MemoryViewer.session() != s || s.visit != this) return;
            if (s.projectEdit != s.savedEdit || busy) {
                s.playingProject = false;
                NativeUi.setScreen(mc, MemoryViewerScreen.projects());
                return;
            }
            if (index + 1 < project.cuts().size()) {
                shot = index + 1;
                MemoryViewer.openProject(mc, new Visit(project, index + 1, action, movie), s.back);
            } else {
                s.visit = new Visit(project, index, Action.EDIT, null);
                NativeUi.setScreen(mc, MemoryViewerScreen.projects());
            }
        }
    }

    static void open(Minecraft mc, MemoryViewer.Session s, Action action) {
        if (!ready() || selected() == null || s.loading || MemoryExport.active()) return;
        if (action == Action.EXPORT && MemoryFfmpeg.find() == null) {
            MemoryFfmpeg.openConsent(mc, NativeUi.screen(mc), () -> {
                if (MemoryViewer.session() == s) open(mc, s, action);
            });
            return;
        }
        if (action != Action.EDIT) shot = 0;
        var movie = action == Action.EXPORT ? new MemoryProjectMovie(MemoryExport.directory(), selected().cuts().size()) : null;
        MemoryViewer.openProject(mc, new Visit(selected(), shot, action, movie), s.back);
    }
}
