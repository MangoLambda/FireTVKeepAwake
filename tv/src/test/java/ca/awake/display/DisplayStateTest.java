package ca.awake.display;

import static ca.awake.display.DisplayState.Action.*;
import static org.junit.Assert.*;
import org.junit.Test;

public class DisplayStateTest {
    private final DisplayState state = new DisplayState();

    @Test public void silkToHomeAndBack() {
        assertEquals(KEEP_AWAKE, state.check(true, true, false, 0));
        assertEquals(WAIT, state.check(true, false, true, 5000));
        assertEquals(WAIT, state.check(true, false, true, 14999));
        assertEquals(REOPEN, state.check(true, false, true, 15000));
        assertEquals(KEEP_AWAKE, state.check(true, true, false, 17000));
    }

    @Test public void sleepAndSwitchingAppsCancelRecovery() {
        assertEquals(WAIT, state.check(true, false, true, 0));
        assertEquals(WAIT, state.check(false, false, true, 11000));
        assertEquals(WAIT, state.check(false, true, false, 12000));
        assertEquals(WAIT, state.check(true, false, true, 20000));
        assertEquals(WAIT, state.check(true, false, false, 31000));
        assertEquals(WAIT, state.check(true, false, true, 32000));
    }

    @Test public void bootAtHomeAndFailedLaunchBackoff() {
        assertEquals(WAIT, state.check(true, false, true, 0));
        assertEquals(REOPEN, state.check(true, false, true, 10000));
        assertEquals(WAIT, state.check(true, false, true, 12000));
        assertEquals(REOPEN, state.check(true, false, true, 40000));
        assertEquals(REOPEN, state.check(true, false, true, 70000));
        assertEquals(FAILED, state.check(true, false, true, 100000));
    }

    @Test public void onlyWebPages() {
        assertTrue(DisplayState.validUrl("https://example.org/tv?screen=2"));
        assertFalse(DisplayState.validUrl("file:///private"));
        assertFalse(DisplayState.validUrl("https://user:pass@example.org"));
        assertFalse(DisplayState.validUrl("http://"));
    }
}
