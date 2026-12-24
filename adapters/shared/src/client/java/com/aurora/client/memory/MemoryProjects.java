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
    private static final java.util.concurrent.ExecutorService IO = java.util.concurrent.Executors.newSingleThreadExecutor(
            Thread.ofPlatform().daemon().name("Aurora-Projects").factory());

    static void shutdown() {
        IO.shutdown();
        try { IO.awaitTermination(4, java.util.concurrent.TimeUnit.SECONDS); }
        catch (InterruptedException interrupted) { Thread.currentThread().interrupt(); }
    }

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
        if (selected() == null) return "No shots yet";
        var cut = selected().cuts().get(shot);
        String name = com.aurora.client.util.StreamerMode.hideOtherNames() ? "Clip"
                : cut.file().substring(0, cut.file().length() - MemoryClipFile.EXTENSION.length());
        return "Shot " + (shot + 1) + "/" + selected().cuts().size() + "  " + name;
    }

    /** Reads the projects the first time a page needs them. A failed read waits for the player to retry. */
    static void ensureLoaded() { if (!loaded && error == null) load(); }

    static void load() {
        if (busy || loaded && error == null) return;
        busy = true;
        CompletableFuture.supplyAsync(() -> {
            try { return STORE.load(); }
            catch (IOException e) { throw new CompletionException(e); }
        }, IO).whenCompleteAsync((result, failure) -> {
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

    static List<MemoryProject> library() { return library; }

    static void resume(Minecraft mc, MemoryLibraryScreen parent, int index) {
        if (!ready() || index < 0 || index >= library.size()) return;
        if (index != project) shot = 0;
        project = index;
        var visit = new Visit(selected(), shot, Action.EDIT, null);
        MemoryViewer.watch(mc, parent, visit.cut().source(MemoryClips.directory()),
                new MemoryViewer.Start(0, MemoryCamera.Mode.FREE, null, null, visit));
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

    /** The clip as it is being edited now. */
    static MemoryProject.Cut capture(MemoryViewer.Session s) {
        return new MemoryProject.Cut(s.file.getFileName().toString(), s.meta.recordedAt().toString(),
                s.meta.protocolVersion(), s.meta.startMs(), s.meta.durationMs(), s.positionFromStart(),
                s.mode.name(), (int) Math.round(s.playback.selectedSpeed() * 100), s.lensFov, s.lensRoll,
                s.targetId, s.editsJson, s.reel.selection());
    }

    // Compare immutable snapshots at navigation/save boundaries, never during rendering.
    static boolean dirty(MemoryViewer.Session s) {
        return s.visit != null && !s.projectBaseline.equals(capture(s));
    }

    static String invalidName(String name) {
        if (name.isBlank() || name.length() > 48 || name.chars().anyMatch(Character::isISOControl))
            return "Enter a project name";
        return library.stream().anyMatch(p -> p.name().equalsIgnoreCase(name.strip()))
                ? "That name is already used" : null;
    }

    private static boolean playable(MemoryViewer.Session s) {
        if (!s.loading && s.outputRange() != null) return true;
        MemoryNotices.editorStatus("Choose a range with playable footage");
        return false;
    }

    static void create(MemoryViewer.Session s, String name) {
        if (!ready() || s != MemoryViewer.session()) return;
        if (!playable(s)) return;
        if (invalidName(name) != null) {
            MemoryNotices.editorStatus("Choose a new project name");
            return;
        }
        var copy = new ArrayList<>(library);
        copy.add(new MemoryProject(name, List.of(capture(s))));
        save(copy, copy.size() - 1, 0, null);
    }

    static void append(MemoryViewer.Session s) {
        if (!ready() || selected() == null) return;
        if (!playable(s)) return;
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
        if (s.visit == null || !ready() || !playable(s)) return;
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
        busy = true;
        revision++;
        CompletableFuture.runAsync(() -> {
            try { STORE.save(snapshot); }
            catch (IOException e) { throw new CompletionException(e); }
        }, IO).whenCompleteAsync((ignored, failure) -> {
            busy = false;
            revision++;
            if (failure != null) {
                if (failure.getCause() instanceof MemoryProject.TooLarge) {
                    MemoryNotices.record("Projects reached 16 MiB. Remove shots to make room");
                    return;
                }
                error = "Save failed. Reload projects";
                loaded = false;
                MemoryNotices.record("Project not saved. Check projects.json and disk space");
                return;
            }
            // Resolve against the last loaded copy before replacing it. This preserves
            // identity across a reload and distinguishes two equal shots after a move.
            var session = MemoryViewer.session();
            int owner = session == null || session.visit == null ? -1 : library.indexOf(session.visit.project);
            var opened = owner < 0 ? null : library.get(owner).cuts().get(session.visit.index);
            library = snapshot;
            project = next;
            shot = index;
            if (editing != null) {
                editing.visit = new Visit(selected(), index, Action.EDIT, null);
                editing.projectBaseline = editing.visit.cut();
                if (editing == MemoryViewer.session() && !dirty(editing))
                    MemoryNotices.editorStatus("Shot saved");
            } else {
                // A reorder retains each immutable shot object, even if two shots
                // have identical contents. Keep the editor on that exact shot.
                if (opened != null && !session.playingProject) {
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
        boolean advance(Minecraft mc, MemoryViewer.Session s) {
            if (MemoryViewer.session() != s || s.visit != this) return false;
            // Automatic playback advances the playhead. It must not mask a camera,
            // speed, selection or edit change made while the reel was playing.
            var current = capture(s);
            if (!s.projectBaseline.at(current.position()).equals(current) || busy) {
                s.playingProject = false;
                NativeUi.setScreen(mc, MemoryViewerScreen.projects());
                return false;
            }
            if (index + 1 < project.cuts().size()) {
                shot = index + 1;
                MemoryViewer.openProject(mc, new Visit(project, index + 1, action, movie), s.back);
                return true;
            } else {
                s.visit = new Visit(project, index, Action.EDIT, null);
                s.projectBaseline = current;
                NativeUi.setScreen(mc, MemoryViewerScreen.projects());
                return false;
            }
        }
    }

    static void open(Minecraft mc, MemoryViewer.Session s, Action action) {
        if (!ready() || selected() == null || s.loading || MemoryExport.busy()) return;
        if (action == Action.EXPORT && MemoryFfmpeg.find() == null) {
            MemoryFfmpeg.openConsent(mc, NativeUi.screen(mc), () -> {
                if (MemoryViewer.session() == s) open(mc, s, action);
            });
            return;
        }
        if (action != Action.EDIT) shot = 0;
        var movie = action == Action.EXPORT ? new MemoryProjectMovie(MemoryExport.directory(),
                selected().cuts().size(), com.aurora.client.util.StreamerMode.hideOtherNames() ? "Reel" : selected().name(),
                com.aurora.client.config.MemorySettings.projectExport(com.aurora.client.config.AuroraConfig.get())) : null;
        MemoryViewer.openProject(mc, new Visit(selected(), shot, action, movie), s.back);
    }
}
