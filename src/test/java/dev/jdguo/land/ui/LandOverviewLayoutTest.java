package dev.jdguo.land.ui;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LandOverviewLayoutTest {
    @Test void cardsListAndFooterFitAtGuiScalesOneThroughFour() {
        for (int[] size : new int[][] {{320, 180}, {427,240}, {480,270}, {640,360}, {960,540}, {1920,1080}}) {
            var l = LandOverviewLayout.fit(size[0], size[1]);
            assertTrue(l.x() >= 8 && l.x()+l.width() <= size[0]-8);
            assertTrue(l.listTop() + l.visibleRows()*LandOverviewLayout.ROW <= l.firstAction()-5);
            assertTrue(l.firstAction()+20 < l.secondAction());
            assertTrue(l.secondAction()+20 <= size[1]-5);
            assertTrue(l.visibleRows() >= 1);
        }
    }
}
