package com.darkyoddha.modsync.client;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;

/**
 * Screen API differences inside the 26.x line, so one jar runs on 26.1 - 26.4. The jar is built against
 * 26.3; what only exists in 26.4 is looked up at runtime.
 * <ul>
 * <li>Drawing: 26.1 - 26.3 call {@code Screen.extractRenderState(GuiGraphicsExtractor, int, int, float)},
 * 26.4 calls {@code extractRenderState(GuiGraphicsExtractor)}. ModSync's screens declare both (the one-argument
 * one is kept by name in proguard.pro) and both draw the same contents.</li>
 * <li>Widgets: {@code AbstractWidget.visible} is a public field before 26.4 and protected from 26.4 on, which
 * adds {@code setVisible(boolean)}.</li>
 * </ul>
 */
public final class ScreenCompat {

    private static final MethodType EXTRACT_26_4 = MethodType.methodType(void.class, GuiGraphicsExtractor.class);
    private static final Method SET_VISIBLE = findSetVisible();

    private ScreenCompat() {
    }

    /**
     * {@code super.extractRenderState(extractor)} for a screen class, or null before 26.4. Call it from the
     * screen class itself, passing {@code MethodHandles.lookup()}: only that class may call its super method.
     */
    public static MethodHandle superExtract(MethodHandles.Lookup lookup, Class<? extends Screen> screenClass) {
        try {
            return lookup.findSpecial(Screen.class, "extractRenderState", EXTRACT_26_4, screenClass);
        } catch (NoSuchMethodException | IllegalAccessException e) {
            return null; // Minecraft 26.1 - 26.3
        }
    }

    /** Runs a handle from {@link #superExtract}. */
    public static void callSuper(MethodHandle superExtract, Screen screen, GuiGraphicsExtractor extractor) {
        if (superExtract == null) {
            return;
        }
        try {
            superExtract.invokeWithArguments(screen, extractor);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable t) {
            throw new RuntimeException(t);
        }
    }

    /** Shows or hides a widget on every 26.x version. */
    public static void setVisible(AbstractWidget widget, boolean visible) {
        if (SET_VISIBLE != null) {
            try {
                SET_VISIBLE.invoke(widget, visible);
                return;
            } catch (ReflectiveOperationException ignored) {
                // fall back to the field
            }
        }
        widget.visible = visible; // public before 26.4 (only reached there)
    }

    private static Method findSetVisible() {
        try {
            return AbstractWidget.class.getMethod("setVisible", boolean.class);
        } catch (NoSuchMethodException e) {
            return null; // before 26.4
        }
    }
}
