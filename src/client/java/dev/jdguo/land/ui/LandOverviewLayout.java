package dev.jdguo.land.ui;

/** Geometry in scaled GUI pixels; list and footer never overlap. */
record LandOverviewLayout(int x, int width, int listTop, int firstAction, int secondAction, int visibleRows) {
    static final int ROW = 23;

    static LandOverviewLayout fit(int screenWidth, int screenHeight) {
        int width = Math.min(472, screenWidth - 16);
        int first = screenHeight - 48;
        int top = 92;
        int count = Math.max(0, (first - top - 5) / ROW);
        return new LandOverviewLayout((screenWidth - width) / 2, width, top, first, screenHeight - 25, count);
    }
}
