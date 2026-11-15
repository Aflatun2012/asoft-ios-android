package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class RootedGrantTest {
    @Test
    public void uidZeroWithExitZeroIsRoot() {
        RootedGrant.Result r = RootedGrant.parse("uid=0(root) gid=0(root) groups=0(root) context=u:r:ksu:s0\n", 0);
        assertEquals(RootedGrant.State.GRANTED, r.state);
        assertTrue(r.granted());
        assertEquals(0, r.uid);
        assertEquals("u:r:ksu:s0", r.context);
        assertEquals("Root is allowed (u:r:ksu:s0).", r.words());
    }

    @Test
    public void aShellUidIsNotRoot() {
        RootedGrant.Result r = RootedGrant.parse("uid=2000(shell) gid=2000(shell) context=u:r:shell:s0", 0);
        assertEquals(RootedGrant.State.DENIED, r.state);
        assertFalse(r.granted());
        assertEquals(2000, r.uid);
    }

    @Test
    public void aDenialIsAnExitCodeAndNoUid() {
        RootedGrant.Result r = RootedGrant.parse("", 1);
        assertEquals(RootedGrant.State.DENIED, r.state);
        assertEquals(-1, r.uid);
        assertTrue(r.words().startsWith("Root was not allowed"));
    }

    @Test
    public void rootWithABadExitIsNotTaken() {
        assertEquals(RootedGrant.State.DENIED, RootedGrant.parse("uid=0(root) context=u:r:su:s0", 1).state);
    }

    @Test
    public void suThatCannotRunIsNotFound() {
        RootedGrant.Result r = RootedGrant.ask(new String[] {"/definitely/not/a/su", "-c", "id"}, 2000);
        assertEquals(RootedGrant.State.NOT_FOUND, r.state);
        assertFalse(r.granted());
        assertTrue(r.words().contains("no su"));
    }

    @Test
    public void theOutputIsBounded() {
        StringBuilder b = new StringBuilder("uid=0(root) ");
        for (int i = 0; i < 1000; i++) {
            b.append("x");
        }
        assertEquals(500, RootedGrant.parse(b.toString(), 0).output.length());
    }
}
