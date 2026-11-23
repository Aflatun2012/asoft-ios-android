package com.asoft.ios;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

import java.util.Arrays;
import org.junit.Test;

public class RootedSetTest {
    private static final String HASH = "0123456789abcdef0123456789abcdef0123456789abcdef0123456789abcdef";

    private static final String RUNTIME = "{ \"format\": 1, \"name\": \"oneios-runtime\", \"version\": \"0.1.0\","
            + " \"arch\": \"arm64\", \"session_abi\": 1, \"image_formats\": [1], \"xnuhost\": \"bin/xnuhost\","
            + " \"files\": [ { \"path\": \"bin/xnuhost\", \"size\": 1234567, \"sha256\": \"" + HASH
            + "\", \"mode\": \"0755\" } ] }";
    private static final String IMAGE = "{ \"format\": 1, \"name\": \"oneios-image\", \"os\": \"iOS\","
            + " \"version\": \"27.0.1\", \"build\": \"24A5\", \"device\": \"iPhone18,2\","
            + " \"files\": [ { \"path\": \"os.img\", \"size\": 9876543210, \"sha256\": \"" + HASH + "\" } ] }";

    private static RootedSet.Runtime rt(String json) {
        try {
            return RootedSet.runtime(json);
        } catch (RootedSet.Problem p) {
            throw new AssertionError(p.getMessage());
        }
    }

    private static RootedSet.Image im(String json) {
        try {
            return RootedSet.image(json);
        } catch (RootedSet.Problem p) {
            throw new AssertionError(p.getMessage());
        }
    }

    private static void badRuntime(String json) {
        try {
            RootedSet.runtime(json);
            fail("accepted: " + json);
        } catch (RootedSet.Problem p) {
            assertNotNull(p.getMessage());
            assertFalse(p.getMessage().isEmpty());
        }
    }

    private static void badImage(String json) {
        try {
            RootedSet.image(json);
            fail("accepted: " + json);
        } catch (RootedSet.Problem p) {
            assertFalse(p.getMessage().isEmpty());
        }
    }

    private static String runtimeJson(String abi, String formats, String xnuhost, String version) {
        return "{\"version\": " + version + ", \"session_abi\": " + abi + ", \"image_formats\": " + formats
                + ", \"xnuhost\": " + xnuhost + "}";
    }

    private static String imageJson(String format, String version, String build, String device, String files) {
        return "{\"format\": " + format + ", \"version\": " + version + ", \"build\": " + build + ", \"device\": "
                + device + ", \"files\": " + files + "}";
    }

    // ---- runtime.json

    @Test
    public void runtimeExample() {
        RootedSet.Runtime r = rt(RUNTIME);
        assertEquals("0.1.0", r.version);
        assertEquals(1, r.sessionAbi);
        assertEquals(Arrays.asList(1), r.imageFormats);
        assertEquals("bin/xnuhost", r.xnuhost);
        assertEquals(1, RootedSet.SESSION_ABI);
    }

    @Test
    public void runtimeWithoutFilesAndWithExtraKeys() {
        RootedSet.Runtime r = rt("{\"version\":\"1\",\"session_abi\":2,\"image_formats\":[3,1,2],\"xnuhost\":\"x\","
                + "\"future\":{\"a\":[1,2]},\"files\":7}");
        assertEquals(2, r.sessionAbi);
        assertEquals(Arrays.asList(3, 1, 2), r.imageFormats);
        assertEquals("x", r.xnuhost);
    }

    @Test
    public void runtimeNotAnObject() {
        String[] bad = {null, "", "not json", "[]", "[1]", "42", "\"x\"", "null", "true", "{", "{\"a\":}", "{} x"};
        for (String b : bad) {
            badRuntime(b);
        }
    }

    @Test
    public void runtimeEachKeyMissing() {
        badRuntime("{\"session_abi\":1,\"image_formats\":[1],\"xnuhost\":\"x\"}");
        badRuntime("{\"version\":\"1\",\"image_formats\":[1],\"xnuhost\":\"x\"}");
        badRuntime("{\"version\":\"1\",\"session_abi\":1,\"xnuhost\":\"x\"}");
        badRuntime("{\"version\":\"1\",\"session_abi\":1,\"image_formats\":[1]}");
        badRuntime("{}");
    }

    @Test
    public void runtimeVersionWords() {
        String forty = "a123456789012345678901234567890123456789";
        assertEquals(40, forty.length());
        assertEquals(forty, rt(runtimeJson("1", "[1]", "\"x\"", "\"" + forty + "\"")).version);
        assertEquals("0.1.0-rc_2", rt(runtimeJson("1", "[1]", "\"x\"", "\"0.1.0-rc_2\"")).version);
        String[] bad = {"\"" + forty + "0\"", "\"\"", "\".1\"", "\"-1\"", "\"_1\"", "\"1 2\"", "\"1,2\"", "\"1;2\"",
                "\"1\\n\"", "\"\\u00e9\"", "1", "true", "null", "[\"1\"]", "{}"};
        for (String b : bad) {
            badRuntime(runtimeJson("1", "[1]", "\"x\"", b));
        }
    }

    @Test
    public void runtimeAbiBoundaries() {
        assertEquals(1, rt(runtimeJson("1", "[1]", "\"x\"", "\"1\"")).sessionAbi);
        assertEquals(9999, rt(runtimeJson("9999", "[1]", "\"x\"", "\"1\"")).sessionAbi);
        assertEquals(7, rt(runtimeJson("7.0", "[1]", "\"x\"", "\"1\"")).sessionAbi);
        String[] bad = {"0", "10000", "-1", "1.5", "1e9", "1e999", "-0.5", "\"1\"", "true", "null", "[1]", "{}",
                "0.9999"};
        for (String b : bad) {
            badRuntime(runtimeJson(b, "[1]", "\"x\"", "\"1\""));
        }
    }

    @Test
    public void runtimeImageFormats() {
        assertEquals(Arrays.asList(9999), rt(runtimeJson("1", "[9999]", "\"x\"", "\"1\"")).imageFormats);
        StringBuilder sixteen = new StringBuilder("[");
        StringBuilder seventeen = new StringBuilder("[");
        for (int i = 1; i <= 17; i++) {
            if (i <= 16) {
                sixteen.append(i == 1 ? "" : ",").append(i);
            }
            seventeen.append(i == 1 ? "" : ",").append(i);
        }
        assertEquals(16, rt(runtimeJson("1", sixteen + "]", "\"x\"", "\"1\"")).imageFormats.size());
        String[] bad = {seventeen + "]", "[]", "[0]", "[10000]", "[1.5]", "[-1]", "[\"1\"]", "[true]", "[null]",
                "[[1]]", "[1,null]", "[1,0]", "1", "\"1\"", "null", "{}", "{\"a\":1}"};
        for (String b : bad) {
            badRuntime(runtimeJson("1", b, "\"x\"", "\"1\""));
        }
    }

    @Test
    public void runtimeXnuhostIsCheckedLikeTheLauncherDoes() {
        assertEquals("bin/x_y-1.2", rt(runtimeJson("1", "[1]", "\"bin/x_y-1.2\"", "\"1\"")).xnuhost);
        String[] bad = {"\"\"", "\"/bin/x\"", "\"../x\"", "\"a/../x\"", "\"a b\"", "\"a;b\"", "\"a'b\"", "\"a$b\"",
                "\"a\\nb\"", "\"a//b\"", "\"a/\"", "1", "null", "true", "[]", "{}"};
        for (String b : bad) {
            badRuntime(runtimeJson("1", "[1]", b, "\"1\""));
        }
    }

    @Test
    public void runtimeKeyWithAWrongTypeNamesTheFile() {
        try {
            RootedSet.runtime("{\"version\":1,\"session_abi\":1,\"image_formats\":[1],\"xnuhost\":\"x\"}");
            fail();
        } catch (RootedSet.Problem p) {
            assertTrue(p.getMessage(), p.getMessage().contains("runtime.json"));
            assertTrue(p.getMessage(), p.getMessage().contains("version"));
        }
    }

    // ---- manifest.json

    @Test
    public void imageExample() {
        RootedSet.Image i = im(IMAGE);
        assertEquals(1, i.format);
        assertEquals("27.0.1", i.version);
        assertEquals("24A5", i.build);
        assertEquals("iPhone18,2", i.device);
        assertEquals(9876543210L, i.bytes);
    }

    @Test
    public void imageBytesSumAndFallbacks() {
        assertEquals(30, im(imageJson("1", "\"1\"", "\"b\"", "\"d\"",
                "[{\"size\":10},{\"size\":20,\"path\":\"x\"}]")).bytes);
        assertEquals(0, im(imageJson("1", "\"1\"", "\"b\"", "\"d\"", "[]")).bytes);
        assertEquals(0, im(imageJson("1", "\"1\"", "\"b\"", "\"d\"", "[{\"size\":0}]")).bytes);
        assertEquals(9007199254740992L, im(imageJson("1", "\"1\"", "\"b\"", "\"d\"",
                "[{\"size\":9007199254740992}]")).bytes);
        String[] minusOne = {"null", "1", "\"x\"", "{}", "[1]", "[null]", "[{}]", "[{\"size\":\"5\"}]",
                "[{\"size\":-1}]", "[{\"size\":1.5}]", "[{\"size\":1e30}]", "[{\"size\":5},{\"path\":\"a\"}]",
                "[{\"size\":5},7]", "[{\"size\":9007199254740992},{\"size\":1}]", "[{\"size\":true}]"};
        for (String f : minusOne) {
            assertEquals(f, -1, im(imageJson("1", "\"1\"", "\"b\"", "\"d\"", f)).bytes);
        }
        assertEquals(-1, im("{\"format\":1,\"version\":\"1\",\"build\":\"b\",\"device\":\"d\"}").bytes);
    }

    @Test
    public void imageNotAnObject() {
        String[] bad = {null, "", "x", "[]", "7", "\"x\"", "null", "{"};
        for (String b : bad) {
            badImage(b);
        }
    }

    @Test
    public void imageEachKeyMissing() {
        badImage("{\"version\":\"1\",\"build\":\"b\",\"device\":\"d\"}");
        badImage("{\"format\":1,\"build\":\"b\",\"device\":\"d\"}");
        badImage("{\"format\":1,\"version\":\"1\",\"device\":\"d\"}");
        badImage("{\"format\":1,\"version\":\"1\",\"build\":\"b\"}");
        badImage("{}");
    }

    @Test
    public void imageFormatBoundaries() {
        assertEquals(1, im(imageJson("1", "\"1\"", "\"b\"", "\"d\"", "[]")).format);
        assertEquals(9999, im(imageJson("9999", "\"1\"", "\"b\"", "\"d\"", "[]")).format);
        String[] bad = {"0", "10000", "-1", "1.5", "\"1\"", "true", "null", "[1]", "{}", "1e999"};
        for (String b : bad) {
            badImage(imageJson(b, "\"1\"", "\"b\"", "\"d\"", "[]"));
        }
    }

    @Test
    public void imageWordsAllowACommaButNotMore() {
        RootedSet.Image i = im(imageJson("1", "\"27.0.1\"", "\"24A5-b_1\"", "\"iPhone18,2\"", "[]"));
        assertEquals("iPhone18,2", i.device);
        String forty = "a123456789012345678901234567890123456789";
        assertEquals(forty, im(imageJson("1", "\"" + forty + "\"", "\"b\"", "\"d\"", "[]")).version);
        assertEquals(forty, im(imageJson("1", "\"1\"", "\"" + forty + "\"", "\"d\"", "[]")).build);
        assertEquals(forty, im(imageJson("1", "\"1\"", "\"b\"", "\"" + forty + "\"", "[]")).device);
        String[] bad = {"\"" + forty + "0\"", "\"\"", "\".1\"", "\",1\"", "\"-1\"", "\"_1\"", "\"1 2\"", "\"1;2\"",
                "\"1'2\"", "\"1$2\"", "\"1\\n\"", "\"1/2\"", "1", "true", "null", "[]", "{}"};
        for (String b : bad) {
            badImage(imageJson("1", b, "\"b\"", "\"d\"", "[]"));
            badImage(imageJson("1", "\"1\"", b, "\"d\"", "[]"));
            badImage(imageJson("1", "\"1\"", "\"b\"", b, "[]"));
        }
    }

    @Test
    public void runtimeWordsDoNotAllowAComma() {
        badRuntime(runtimeJson("1", "[1]", "\"x\"", "\"1,2\""));
    }

    // ---- mismatch

    @Test
    public void mismatch() {
        RootedSet.Runtime r = rt(RUNTIME);
        RootedSet.Image i = im(IMAGE);
        assertNull(RootedSet.mismatch(r, i));

        RootedSet.Runtime abi2 = rt(runtimeJson("2", "[1]", "\"x\"", "\"1\""));
        String m1 = RootedSet.mismatch(abi2, i);
        assertNotNull(m1);
        assertTrue(m1, m1.contains("2") && m1.contains("ABI"));

        RootedSet.Image f3 = im(imageJson("3", "\"1\"", "\"b\"", "\"d\"", "[]"));
        String m2 = RootedSet.mismatch(r, f3);
        assertNotNull(m2);
        assertTrue(m2, m2.contains("3"));

        RootedSet.Runtime many = rt(runtimeJson("1", "[1,2,3]", "\"x\"", "\"1\""));
        assertNull(RootedSet.mismatch(many, f3));
        assertNull(RootedSet.mismatch(many, i));

        RootedSet.Runtime both = rt(runtimeJson("2", "[1]", "\"x\"", "\"1\""));
        assertNotNull(RootedSet.mismatch(both, f3));

        assertNotNull(RootedSet.mismatch(null, i));
        assertNotNull(RootedSet.mismatch(r, null));
    }
}
