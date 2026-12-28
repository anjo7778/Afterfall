package dev.afterfall;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class LifeRulesTest {
    @Test void panicAndLosses(){
        assertFalse(LifeRules.retreat(6,6,6,1));
        assertTrue(LifeRules.retreat(6,2,2,0));
        assertTrue(LifeRules.retreat(6,6,2,0));
        assertTrue(LifeRules.retreat(6,6,6,4));
        assertTrue(LifeRules.delay(40,80,0)>LifeRules.delay(40,80,40));
    }
    @Test void incubation(){
        assertEquals(0,LifeRules.stage(4500,true));
        assertEquals(1,LifeRules.stage(4500,false));
        assertEquals(2,LifeRules.stage(3600,true));
        assertEquals(3,LifeRules.stage(1200,true));
        assertEquals(0,LifeRules.stage(0,false));
    }
    @Test void adultVariation(){
        for(int i=-500;i<500;i++){
            assertTrue(LifeRules.years(i)>=19 && LifeRules.years(i)<=67);
            assertTrue(LifeRules.height(i)>=.94f && LifeRules.height(i)<1.06f);
            assertTrue(LifeRules.loyalty(i)<=100 && LifeRules.courage(i)<=100);
        }
    }
}
