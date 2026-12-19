package com.lyly.audioeditor;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Per-tool file slots (pure Java, JVM-tested). Each tool owns an
 * isolated slot list: files chosen in one tool never leak into
 * another, so e.g. Merge can only export tracks chosen in Merge.
 * Opening a tool with keepFiles=false starts that tool empty;
 * keepFiles=true keeps that tool's own slots (picker return,
 * internal rebuilds). Other tools' slots are never touched.
 */
public final class ToolFiles<T> {
    private final Map<String, List<T>> byTool =
            new HashMap<String, List<T>>();

    /** The isolated slot list for one tool (created on demand). */
    public List<T> slotsFor(String tool) {
        List<T> slots = byTool.get(tool);
        if (slots == null) {
            slots = new ArrayList<T>();
            byTool.put(tool, slots);
        }
        return slots;
    }

    /**
     * Open a tool: returns its slot list, cleared first unless
     * keepFiles is true.
     */
    public List<T> open(String tool, boolean keepFiles) {
        List<T> slots = slotsFor(tool);
        if (!keepFiles) slots.clear();
        return slots;
    }
}
