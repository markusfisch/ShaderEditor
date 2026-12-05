package de.markusfisch.android.shadereditor.view;

import android.content.Context;
import android.view.View;
import android.view.inputmethod.InputMethodManager;

import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

public class SoftKeyboard {
	public static void hide(Context context, View view) {
		if (context != null && view != null) {
			InputMethodManager imm = ((InputMethodManager) context.getSystemService(
					Context.INPUT_METHOD_SERVICE));
			if (imm != null) {
				imm.hideSoftInputFromWindow(view.getWindowToken(), 0);
			}
		}
	}

	// The view takes the focus.
	public static void show(Context context, View view) {
		if (context != null && view != null && view.requestFocus()) {
			InputMethodManager imm = ((InputMethodManager) context.getSystemService(
					Context.INPUT_METHOD_SERVICE));
			if (imm != null) {
				imm.showSoftInput(view, 0);
			}
		}
	}

	public static boolean isOpen(View view) {
		WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(view);
		return insets != null && insets.isVisible(WindowInsetsCompat.Type.ime());
	}
}
