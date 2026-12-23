package de.markusfisch.android.shadereditor.activity.managers;

import android.view.View;

import androidx.activity.OnBackPressedCallback;
import androidx.annotation.NonNull;
import androidx.appcompat.app.ActionBarDrawerToggle;
import androidx.appcompat.app.AppCompatActivity;
import androidx.appcompat.widget.Toolbar;
import androidx.core.view.GravityCompat;
import androidx.core.view.ViewCompat;
import androidx.drawerlayout.widget.DrawerLayout;

import de.markusfisch.android.shadereditor.R;
import de.markusfisch.android.shadereditor.app.ShaderEditorApp;
import de.markusfisch.android.shadereditor.fragment.EditorFragment;
import de.markusfisch.android.shadereditor.view.SoftKeyboard;
import de.markusfisch.android.shadereditor.widget.FittingLinearLayout;
import de.markusfisch.android.shadereditor.widget.TouchThruDrawerLayout;

public class UIManager {
	private final AppCompatActivity activity;
	private final EditorFragment editorFragment;
	private final ExtraKeysManager extraKeysManager;
	private final ShaderViewManager shaderViewManager;
	private final Toolbar toolbar;
	private final View toolbarFrame;
	private final View statusbar;
	private final View extraKeys;
	private final TouchThruDrawerLayout drawerLayout;

	public final ActionBarDrawerToggle drawerToggle;

	public UIManager(@NonNull AppCompatActivity activity,
			@NonNull EditorFragment editorFragment,
			@NonNull ExtraKeysManager extraKeysManager,
			@NonNull ShaderViewManager shaderViewManager) {
		this.activity = activity;
		this.editorFragment = editorFragment;
		this.extraKeysManager = extraKeysManager;
		this.shaderViewManager = shaderViewManager;

		toolbar = activity.findViewById(R.id.toolbar);
		activity.setSupportActionBar(toolbar);
		toolbarFrame = activity.findViewById(R.id.toolbar_frame);
		statusbar = activity.findViewById(R.id.statusbar);
		extraKeys = activity.findViewById(R.id.extra_keys);
		FittingLinearLayout mainLayout = activity.findViewById(
				R.id.main_layout);
		mainLayout.setFit(this::fitToolbar);

		drawerLayout = activity.findViewById(R.id.drawer_layout);
		drawerToggle = new ActionBarDrawerToggle(
				activity, drawerLayout, toolbar,
				R.string.drawer_open, R.string.drawer_close);
		drawerToggle.setDrawerIndicatorEnabled(true);
		drawerLayout.addDrawerListener(drawerToggle);

		OnBackPressedCallback closeDrawer = new OnBackPressedCallback(false) {
			@Override
			public void handleOnBackPressed() {
				drawerLayout.closeDrawers();
			}
		};
		activity.getOnBackPressedDispatcher().addCallback(activity, closeDrawer);
		drawerLayout.addDrawerListener(new DrawerLayout.SimpleDrawerListener() {
			@Override
			public void onDrawerOpened(@NonNull View drawerView) {
				closeDrawer.setEnabled(true);
			}

			@Override
			public void onDrawerClosed(@NonNull View drawerView) {
				closeDrawer.setEnabled(false);
			}
		});
		// A drawer that is restored open tells no listener.
		drawerLayout.post(() -> closeDrawer.setEnabled(
				drawerLayout.isDrawerOpen(GravityCompat.START)));
	}

	public void setupToolbar(View.OnClickListener menuClickListener,
			View.OnClickListener runClickListener,
			View.OnClickListener toggleCodeClickListener,
			View.OnClickListener showErrorClickListener) {
		View menuBtn = toolbar.findViewById(R.id.menu_btn);
		ViewCompat.setTooltipText(menuBtn, activity.getText(R.string.menu_btn));
		menuBtn.setOnClickListener(menuClickListener);

		View runCode = toolbar.findViewById(R.id.run_code);
		ViewCompat.setTooltipText(runCode, activity.getText(R.string.run_code));
		runCode.setOnClickListener(runClickListener);

		View toggleCode = toolbar.findViewById(R.id.toggle_code);
		ViewCompat.setTooltipText(toggleCode, activity.getText(R.string.toggle_code));
		toggleCode.setOnClickListener(toggleCodeClickListener);

		View showErrors = toolbar.findViewById(R.id.show_errors);
		ViewCompat.setTooltipText(showErrors, activity.getText(R.string.show_errors));
		showErrors.setOnClickListener(showErrorClickListener);
	}

	public void updateUiToPreferences() {
		boolean runInBackground =
				ShaderEditorApp.preferences.doesRunInBackground();
		shaderViewManager.setVisibility(runInBackground);
		toolbar.findViewById(R.id.toggle_code).setVisibility(
				runInBackground ? View.VISIBLE : View.GONE);
		if (!runInBackground && !editorFragment.isCodeVisible()) {
			toggleCodeVisibility();
		}
		toolbar.findViewById(R.id.run_code).setVisibility(
				!ShaderEditorApp.preferences.doesRunOnChange()
						? View.VISIBLE
						: View.GONE);
		extraKeysManager.updateVisibility();
		editorFragment.setShowLineNumbers(
				ShaderEditorApp.preferences.showLineNumbers());
		editorFragment.updateHighlighting();
		activity.invalidateOptionsMenu();
	}

	public boolean isToolbarHidden() {
		return toolbarFrame.getVisibility() != View.VISIBLE;
	}

	// Hide the toolbar while an on-screen keyboard leaves too little room
	// for the code. This is decided on every measure from what is on
	// screen, so without a keyboard the toolbar is always there.
	private boolean fitToolbar(@NonNull FittingLinearLayout layout) {
		boolean hide = ToolbarSpace.stepsAside(
				// Find, in the toolbar's place, leaves the screen as it is.
				toolbar.getVisibility() == View.VISIBLE &&
						editorFragment.isCodeVisible() &&
						SoftKeyboard.isOpen(layout),
				layout.getMeasuredHeight() -
						layout.getPaddingTop() -
						layout.getPaddingBottom() -
						toolbar.getLayoutParams().height -
						(extraKeys.getVisibility() == View.VISIBLE
								? extraKeys.getMeasuredHeight()
								: 0),
				editorFragment.getLineHeight());
		if (hide == isToolbarHidden()) {
			return false;
		}
		toolbarFrame.setVisibility(hide ? View.GONE : View.VISIBLE);
		statusbar.setVisibility(hide ? View.VISIBLE : View.GONE);
		return true;
	}

	public void toggleCodeVisibility() {
		boolean isVisible = editorFragment.toggleCode();
		drawerLayout.setTouchThru(isVisible);
		extraKeysManager.setVisible(!isVisible &&
				ShaderEditorApp.preferences.showExtraKeys());
	}

	public void setToolbarTitle(String name) {
		activity.setTitle(name);
		toolbar.setSubtitle(null);
	}

	public void closeDrawers() {
		drawerLayout.closeDrawers();
	}

	public void setToolbarSubtitle(String subtitle) {
		toolbar.post(() -> toolbar.setSubtitle(subtitle));
	}
}
