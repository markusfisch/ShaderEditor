package de.markusfisch.android.shadereditor.opengl;

// The display tells on the main thread that it changed, the renderer
// reads the rotation on the thread that draws.
final class DeviceRotation {
	private volatile int recorded;
	private int applied;

	void record(int rotation) {
		recorded = rotation;
	}

	int reset(int rotation) {
		recorded = applied = rotation;
		return rotation;
	}

	// The rotation if it changed since the last time, otherwise -1.
	int take() {
		int rotation = recorded;
		if (rotation == applied) {
			return -1;
		}
		applied = rotation;
		return rotation;
	}
}
