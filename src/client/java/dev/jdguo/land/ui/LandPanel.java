package dev.jdguo.land.ui;

import net.minecraft.client.gui.DrawContext;

/** Shared low-contrast panels, borders and inset cards for the LandMod screens. */
final class LandPanel {
    private LandPanel() {}
    static void frame(DrawContext context,int x,int y,int width,int bottom) {
        card(context,x,y,width,bottom-y,0xEF121821);
    }
    static void inset(DrawContext context,int x,int y,int width,int height) {
        card(context,x,y,width,height,0xFF202D3B);
    }
    private static void card(DrawContext context,int x,int y,int width,int height,int color) {
        if (width <= 0 || height <= 0) return;
        context.fill(x,y,x+width,y+height,color);
        context.drawBorder(x,y,width,height,0xFF384657);
    }
}
