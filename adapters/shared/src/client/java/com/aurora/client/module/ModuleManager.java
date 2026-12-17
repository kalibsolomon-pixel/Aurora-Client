package com.aurora.client.module;

import com.aurora.client.config.AuroraConfig;
import com.aurora.client.feature.FeatureCatalog;
import com.aurora.client.ui.util.CardOrder;

import java.util.ArrayList;
import java.util.List;

/**
 * The Modules grid's cards. Derived from {@link FeatureCatalog}, the one
 * list of features, in its order: there is nothing to keep in sync here.
 * The user can arrange their own order ({@link AuroraConfig#moduleCardOrder},
 * 2026-12-10); {@link #getModules()} returns the cards in that order.
 */
public class ModuleManager {
    private static final ModuleManager INSTANCE = new ModuleManager();
    public static ModuleManager getInstance() {
        return INSTANCE;
    }

    private final List<Module> catalog = new ArrayList<>();
    /** The cards in the user's order, rebuilt only when the saved order's list changes. */
    private List<Module> ordered;
    private List<String> orderedFrom;

    private ModuleManager() {
        for (FeatureCatalog.Feature f : FeatureCatalog.featuresOn(FeatureCatalog.Tab.MODULES)) {
            catalog.add(new Module(f.id(), f.name(), f.summary()));
        }
    }

    /**
     * The cards in display order. The same list instance until the order changes, so the
     * screen's per-frame identity check stays cheap.
     */
    public List<Module> getModules() {
        List<String> saved = AuroraConfig.get().moduleCardOrder;
        if (ordered == null || saved != orderedFrom) {
            orderedFrom = saved;
            ordered = List.copyOf(CardOrder.apply(catalog, saved, m -> m.id));
        }
        return ordered;
    }

    /** Moves the card at {@code from} to {@code to}; saves when {@code save}, else only shows it. */
    public void move(int from, int to, boolean save) {
        if (from == to) return;
        AuroraConfig.get().moduleCategories = false;
        setOrder(CardOrder.moved(orderIds(), from, to), save);
    }

    /**
     * Replaces the saved order (a new list, so {@link #getModules()} rebuilds). An order equal to
     * the catalog's is stored empty, so arranging the cards back by hand is no custom order.
     */
    public void setOrder(List<String> ids, boolean save) {
        boolean catalogOrder = ids.size() == catalog.size();
        for (int i = 0; catalogOrder && i < ids.size(); i++) catalogOrder = ids.get(i).equals(catalog.get(i).id);
        AuroraConfig.get().moduleCardOrder = catalogOrder ? new ArrayList<>() : new ArrayList<>(ids);
        if (save) AuroraConfig.save();
    }

    /** The current order as ids, for undoing an unsaved drag. */
    public List<String> orderIds() {
        List<Module> current = getModules();
        List<String> ids = new ArrayList<>(current.size());
        for (Module m : current) ids.add(m.id);
        return ids;
    }

    /** Whether the user has an order of their own. */
    public boolean hasCustomOrder() {
        List<String> saved = AuroraConfig.get().moduleCardOrder;
        return saved != null && !saved.isEmpty();
    }

    /** Back to the catalog order. */
    public void resetOrder() {
        setOrder(List.of(), true);
    }
}
