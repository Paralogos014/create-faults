package dev.createfaults.core;

import org.junit.jupiter.api.Test;

import static dev.createfaults.core.PrecisionRules.*;
import static org.junit.jupiter.api.Assertions.*;

class PrecisionRulesTest {
    @Test void performanceGrowsAroundTheLegacyReference() {
        assertEquals(1,lifetime(STANDARD));
        assertEquals(1,robustness(STANDARD));
        assertEquals(1,speed(STANDARD));
        for (int p=1; p<=100; p++) {
            assertTrue(lifetime(p)>lifetime(p-1));
            assertTrue(robustness(p)>robustness(p-1));
            assertTrue(speed(p)>speed(p-1));
        }
    }

    @Test void handFinishingIsBoundedAndADirectAssemblyCannotImproveABushing() {
        for (int p=0; p<=100; p++) {
            assertTrue(manufacture(-1,p,-1,1,true)<=15);
            assertTrue(manufacture(-1,p,-1,1,false)<=15);
        }
        assertEquals(97, manufacture(-1,100,100,1,true));
        assertEquals(64, manufacture(95,100,100,.4,true));
    }

    @Test void premiumStockReachesTheBonusWhereOrdinaryStockPlateaus() {
        for (double fit : new double[]{.6,1}) {
            int blank=manufacture(-1,-1,-1,fit,false);
            int machine=manufacture(-1,-1,-1,fit,true);
            for(int i=0;i<12;i++) {
                int seat=manufacture(machine,blank,-1,fit,false);
                int next=manufacture(-1,seat,seat,fit,true);
                assertTrue(next>=machine);
                machine=next;
            }
            assertEquals(fit==1 ? 97 : 73,machine);
        }
    }

    @Test void boundedBonusAndInvalidInputs() {
        assertEquals(0,bonusPercent(79));
        assertEquals(5,bonusPercent(80));
        assertEquals(15,bonusPercent(100));
        assertThrows(IllegalArgumentException.class,()->speed(-1));
        assertThrows(IllegalArgumentException.class,()->robustness(101));
        assertThrows(IllegalArgumentException.class,()->manufacture(20,50,-1,Double.NaN,false));
        assertThrows(IllegalArgumentException.class,()->manufacture(20,50,-1,1.01,false));
    }
}
