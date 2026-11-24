package com.asoft.ios;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import org.junit.Test;

public class RootedStoreTest {
    @Test
    public void aStoreOfTheAppsOwnerIsNotForeign() {
        assertFalse(RootedStore.anyForeign(10312, Arrays.asList(10312, 10312, 10312)));
        assertFalse(RootedStore.anyForeign(10312, new ArrayList<Integer>()));
        assertFalse(RootedStore.anyForeign(10312, null));
    }

    @Test
    public void oneEntryOfRootMakesItForeign() {
        assertTrue(RootedStore.anyForeign(10312, Arrays.asList(10312, 0, 10312)));
        assertTrue(RootedStore.anyForeign(10312, Arrays.asList(0)));
        List<Integer> other = Arrays.asList(10312, 10313);
        assertTrue(RootedStore.anyForeign(10312, other));
    }

    @Test
    public void theLookIsBounded() {
        assertTrue(RootedStore.ENTRIES_MAX <= 64);
    }

    @Test
    public void theDialogNamesRootAndTheRootedScreen() {
        assertTrue(RootedStore.TEXT.contains("rooted mode"));
        assertTrue(RootedStore.TEXT.contains("Root is needed once"));
        assertTrue(RootedStore.OPEN.contains("rooted screen"));
    }
}
