package de.markusfisch.android.shadereditor.opengl;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class DeviceRotationTest {
	@Test
	public void aChangedRotationIsTakenOnce() {
		var turn = new DeviceRotation();
		turn.reset(1);
		turn.record(3);
		assertEquals(3, turn.take());
		assertEquals(-1, turn.take());
	}

	@Test
	public void aRotationThatIsBackAgainIsNotTaken() {
		var turn = new DeviceRotation();
		turn.reset(1);
		turn.record(3);
		turn.record(1);
		assertEquals(-1, turn.take());
	}

	@Test
	public void theRotationOfTheSurfaceIsNotTakenAgain() {
		var turn = new DeviceRotation();
		turn.record(3);
		assertEquals(3, turn.reset(3));
		assertEquals(-1, turn.take());
	}
}
