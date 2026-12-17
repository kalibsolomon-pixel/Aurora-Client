package com.aurora.client.adapter;

import com.aurora.client.screen.WindowModes.Bounds;
import com.mojang.blaze3d.platform.Window;

import static org.lwjgl.glfw.GLFW.*;

public final class NativeWindow {
    private NativeWindow() {}

    public static Bounds bounds(Window window) {
        long handle = window.handle();
        boolean maximized = glfwGetWindowAttrib(handle, GLFW_MAXIMIZED) == GLFW_TRUE;
        if (maximized) glfwRestoreWindow(handle);
        int[] x = new int[1], y = new int[1], width = new int[1], height = new int[1];
        glfwGetWindowPos(handle, x, y);
        glfwGetWindowSize(handle, width, height);
        return new Bounds(x[0], y[0], width[0], height[0], maximized);
    }

    public static Bounds display(Window window, boolean workArea) {
        var monitor = window.findBestMonitor();
        if (monitor == null) return null;
        int[] x = new int[1], y = new int[1], width = new int[1], height = new int[1];
        long id = monitor.getMonitor();
        if (workArea) glfwGetMonitorWorkarea(id, x, y, width, height);
        else {
            glfwGetMonitorPos(id, x, y);
            var mode = glfwGetVideoMode(id);
            if (mode == null) return null;
            width[0] = mode.width();
            height[0] = mode.height();
        }
        return new Bounds(x[0], y[0], width[0], height[0], false);
    }

    public static void apply(Window window, Bounds b, boolean decorated) {
        long handle = window.handle();
        glfwSetWindowAttrib(handle, GLFW_DECORATED, decorated ? GLFW_TRUE : GLFW_FALSE);
        glfwSetWindowPos(handle, b.x(), b.y());
        glfwSetWindowSize(handle, b.width(), b.height());
        if (b.maximized()) glfwMaximizeWindow(handle);
    }
}
