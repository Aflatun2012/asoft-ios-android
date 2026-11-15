package com.asoft.ios;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashMap;
import java.util.Map;
import org.junit.Test;

public class RootedAskTest {
    private static final class Mem implements RootedAsk.Store {
        final Map<String, Boolean> m = new HashMap<>();

        @Override
        public boolean getBoolean(String key) {
            return Boolean.TRUE.equals(m.get(key));
        }

        @Override
        public void putBoolean(String key, boolean value) {
            m.put(key, value);
        }
    }

    @Test
    public void theQuestionIsDueOnceRootIsFoundOnAnOfferedPhone() {
        assertTrue(RootedAsk.due(true, true, new Mem()));
    }

    @Test
    public void onceItWasShownItIsNeverDueAgain() {
        Mem s = new Mem();
        assertTrue(RootedAsk.due(true, true, s));
        RootedAsk.shown(s);
        assertFalse(RootedAsk.due(true, true, s));
        // not on the next start either: a new store over the same facts
        Mem again = new Mem();
        again.m.putAll(s.m);
        assertFalse(RootedAsk.due(true, true, again));
        assertFalse(RootedAsk.due(true, true, again));
    }

    @Test
    public void aPhoneWithoutRootIsNotAskedAndKeepsTheQuestion() {
        Mem s = new Mem();
        assertFalse(RootedAsk.due(false, true, s));
        assertFalse(s.getBoolean(RootedAsk.KEY_ASKED));
        // root comes later (a root manager installed): now it is due, once
        assertTrue(RootedAsk.due(true, true, s));
    }

    @Test
    public void aPhoneTheModeIsNotOfferedOnIsNotAskedAndKeepsTheQuestion() {
        Mem s = new Mem();
        assertFalse(RootedAsk.due(true, false, s));
        assertFalse(s.getBoolean(RootedAsk.KEY_ASKED));
    }
}
