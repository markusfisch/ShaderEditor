package de.markusfisch.android.shadereditor.view;

import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.util.TypedValue;
import android.view.View;
import android.view.Window;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;

import de.markusfisch.android.shadereditor.R;
import de.markusfisch.android.shadereditor.app.ShaderEditorApp;

public class SystemBarMetrics {
	public static int getToolBarHeight(@NonNull Context context) {
		TypedValue tv = new TypedValue();
		return context.getTheme().resolveAttribute(
				android.R.attr.actionBarSize,
				tv,
				true) ? TypedValue.complexToDimensionPixelSize(
				tv.data,
				context.getResources().getDisplayMetrics()) : 0;
	}

	public static void initMainLayout(
			@NonNull AppCompatActivity activity,
			@Nullable Rect insets) {
		Window window = activity.getWindow();

		// Expand layout below system bars.
		window.getDecorView().setSystemUiVisibility(
				View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
						View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
						View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

		View navbar = activity.findViewById(R.id.navbar);
		// System bars no longer have a background from SDK35+.
		if (Build.VERSION.SDK_INT < Build.VERSION_CODES.VANILLA_ICE_CREAM) {
			int color = ShaderEditorApp.preferences.getSystemBarColor();
			window.setStatusBarColor(color);
			window.setNavigationBarColor(color);
		} else if (navbar != null) {
			navbar.setVisibility(View.VISIBLE);
		}

		View mainLayout = activity.findViewById(R.id.main_layout);
		if (mainLayout != null) {
			setWindowInsets(mainLayout,
					activity.findViewById(R.id.toolbar),
					activity.findViewById(R.id.statusbar),
					navbar,
					insets);
		}
	}

	private static void setWindowInsets(
			final View mainLayout,
			@Nullable final View toolbar,
			@Nullable final View statusbar,
			@Nullable final View navbar,
			@Nullable final Rect windowInsets) {
		ViewCompat.setOnApplyWindowInsetsListener(mainLayout, (v, insets) -> {
			Insets systemBarsInsets = insets.getInsets(
					WindowInsetsCompat.Type.systemBars() |
							WindowInsetsCompat.Type.ime());
			int left = systemBarsInsets.left;
			int top = systemBarsInsets.top;
			int right = systemBarsInsets.right;
			int bottom = systemBarsInsets.bottom;

			mainLayout.setPadding(left, 0, right, bottom);
			if (windowInsets != null) {
				windowInsets.set(left, top, right, bottom);
			}

			if (toolbar != null &&
					toolbar.getPaddingTop() == 0 &&
					top > 0) {
				toolbar.setPadding(0, top, 0, 0);
				toolbar.getLayoutParams().height += top;
			}
			// Find, in the toolbar's place, once it was made.
			View find = mainLayout.findViewById(R.id.find_bar);
			if (find != null) {
				find.setPadding(find.getPaddingLeft(), top,
						find.getPaddingRight(), find.getPaddingBottom());
			}
			if (statusbar != null) {
				statusbar.getLayoutParams().height = top;
				statusbar.requestLayout();
			}

			if (bottom > 0) {
				if (navbar != null) {
					navbar.getLayoutParams().height = bottom;
				}
			}

			return insets;
		});
	}
}