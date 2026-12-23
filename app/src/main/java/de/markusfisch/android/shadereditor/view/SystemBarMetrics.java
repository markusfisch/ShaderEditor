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
		final View drawer = mainLayout.findViewById(R.id.menu_frame);
		final View extraKeys = mainLayout.findViewById(R.id.extra_keys);
		final int extraKeysPadding = extraKeys != null
				? extraKeys.getPaddingLeft()
				: 0;
		// The main layout's editor keeps out of the cutout by itself.
		final View content = drawer == null
				? mainLayout.findViewById(R.id.content_frame)
				: null;
		ViewCompat.setOnApplyWindowInsetsListener(mainLayout, (v, insets) -> {
			Insets systemBarsInsets = insets.getInsets(
					WindowInsetsCompat.Type.systemBars() |
							WindowInsetsCompat.Type.ime());
			int left = systemBarsInsets.left;
			int top = systemBarsInsets.top;
			int right = systemBarsInsets.right;
			int bottom = systemBarsInsets.bottom;
			Insets cutout = getCutoutInsets(insets);

			mainLayout.setPadding(left, 0, right, bottom);
			if (windowInsets != null) {
				windowInsets.set(left + cutout.left, top,
						right + cutout.right, bottom);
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
				find.setPadding(cutout.left, top,
						cutout.right, find.getPaddingBottom());
			}
			if (toolbar != null) {
				toolbar.setPadding(cutout.left, toolbar.getPaddingTop(),
						cutout.right, 0);
			}
			if (drawer != null) {
				drawer.setPadding(cutout.left, 0, 0, 0);
			}
			if (extraKeys != null) {
				extraKeys.setPadding(extraKeysPadding + cutout.left,
						extraKeys.getPaddingTop(), cutout.right,
						extraKeys.getPaddingBottom());
			}
			if (content != null) {
				content.setPadding(cutout.left, 0, cutout.right, 0);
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

	// In landscape, a camera cutout is at a side, outside the system bars.
	public static Insets getCutoutInsets(@NonNull WindowInsetsCompat insets) {
		Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
		Insets cutout = insets.getInsets(
				WindowInsetsCompat.Type.displayCutout());
		return Insets.of(Math.max(0, cutout.left - bars.left), 0,
				Math.max(0, cutout.right - bars.right), 0);
	}
}