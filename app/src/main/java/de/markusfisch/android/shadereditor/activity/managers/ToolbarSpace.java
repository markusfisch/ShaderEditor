package de.markusfisch.android.shadereditor.activity.managers;

final class ToolbarSpace {
	static final int MIN_LINES = 3;

	private ToolbarSpace() {
	}

	static boolean stepsAside(boolean typing, int room, int lineHeight) {
		return typing && room < MIN_LINES * lineHeight;
	}
}
