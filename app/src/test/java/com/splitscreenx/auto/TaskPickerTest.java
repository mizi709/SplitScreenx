package com.splitscreenx.auto;

import static org.junit.Assert.*;

import org.junit.Test;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

public class TaskPickerTest {
    private static final Set<String> SKIP = new HashSet<>(Arrays.asList("com.splitscreenx.auto", "com.miui.home"));

    @Test
    public void takesTheVisibleApp() {
        TaskPicker.Task t = TaskPicker.pick("com.old/.A|0|0|1\ncom.waze/.MainActivity|999|1|1\n", SKIP, false);
        assertEquals("com.waze", t.pkg);
        assertEquals("com.waze/.MainActivity", t.component);
        assertEquals(999, t.user);
    }

    @Test
    public void neverTakesHomeRecentsOrOurselves() {
        String list = "com.splitscreenx.auto/.RemoteActivity|0|1|1\ncom.miui.home/.Launcher|0|1|1\ncom.other.home/.H|0|1|2\n";
        assertNull(TaskPicker.pick(list, SKIP, false));
        assertNull(TaskPicker.pick(list, SKIP, true));
    }

    @Test
    public void lastUsedAppOnlyFromTheRemote() {
        String list = "com.splitscreenx.auto/.RemoteActivity|0|1|1\ncom.youtube/.Watch|0|0|1\n";
        assertNull(TaskPicker.pick(list, SKIP, false));
        assertEquals("com.youtube", TaskPicker.pick(list, SKIP, true).pkg);
    }

    @Test
    public void survivesBadInput() {
        for (String s : new String[]{null, "", "?", "a|b", "/x|0|1|1", "pkg/|0|1|1", "\n\n"}) {
            assertNull(TaskPicker.pick(s, SKIP, true));
        }
        assertEquals(-1, TaskPicker.pick("a.b/.C|-10000|1|0", SKIP, false).user);
    }
}
