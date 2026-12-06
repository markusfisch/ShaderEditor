package de.markusfisch.android.shadereditor.activity.managers;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class ToolbarSpaceTest {
	@Test
	public void stepsAsideOnlyForTooLittleCode() {
		// Landscape with a docked keyboard: 8 px where a line is 37.
		assertTrue(ToolbarSpace.stepsAside(true, 8, 37));
		assertTrue(ToolbarSpace.stepsAside(true, 110, 37));
		assertFalse(ToolbarSpace.stepsAside(true, 111, 37));
		// A floating keyboard takes no room.
		assertFalse(ToolbarSpace.stepsAside(true, 700, 37));
		// No keyboard or no code.
		assertFalse(ToolbarSpace.stepsAside(false, 8, 37));
		// Less than no room, as in split screen.
		assertTrue(ToolbarSpace.stepsAside(true, -40, 37));
	}
}
