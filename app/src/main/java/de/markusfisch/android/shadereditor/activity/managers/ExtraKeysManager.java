package de.markusfisch.android.shadereditor.activity.managers;

import android.app.Activity;
import android.view.View;
import android.view.ViewTreeObserver;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.recyclerview.widget.DividerItemDecoration;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.util.List;
import java.util.Objects;

import de.markusfisch.android.shadereditor.R;
import de.markusfisch.android.shadereditor.adapter.CompletionsAdapter;
import de.markusfisch.android.shadereditor.app.ShaderEditorApp;

public class ExtraKeysManager implements ViewTreeObserver.OnGlobalLayoutListener,
		ViewTreeObserver.OnGlobalFocusChangeListener {
	public interface Editor {
		void insert(@NonNull CharSequence text, boolean completesWord);
	}

	@NonNull
	private final View extraKeysView;
	@NonNull
	private final View insertTabView;
	@NonNull
	private final CompletionsAdapter completionsAdapter;

	public ExtraKeysManager(@NonNull Activity activity,
			@NonNull View rootView, @NonNull Editor editor) {
		this.extraKeysView = rootView.findViewById(R.id.extra_keys);

		insertTabView = extraKeysView.findViewById(R.id.insert_tab);
		insertTabView.setOnClickListener(v -> editor.insert("\t", false));

		RecyclerView completions = extraKeysView.findViewById(R.id.completions);
		completions.setLayoutManager(new LinearLayoutManager(
				activity, RecyclerView.HORIZONTAL, false));
		completionsAdapter = new CompletionsAdapter(editor::insert);
		completions.setAdapter(completionsAdapter);

		var divider = new DividerItemDecoration(
				completions.getContext(), DividerItemDecoration.HORIZONTAL);
		divider.setDrawable(Objects.requireNonNull(ContextCompat.getDrawable(
				activity, R.drawable.divider_with_padding_vertical)));
		completions.addItemDecoration(divider);
		if (ShaderEditorApp.preferences.useNewEditor()) {
			// A new list shows in the next frame and binds the rows of
			// the last one instead of inflating new ones.
			completions.setItemAnimator(null);
			completions.getRecycledViewPool().setMaxRecycledViews(0, 32);
		}
		completions.getViewTreeObserver().addOnGlobalLayoutListener(this);
		completions.getViewTreeObserver().addOnGlobalFocusChangeListener(this);

		updateVisibility();
	}

	// A screen made again by recreate() keeps its window, and with it
	// this observer: stop listening, or it keeps the old screen alive.
	public void destroy() {
		ViewTreeObserver observer = extraKeysView.findViewById(
				R.id.completions).getViewTreeObserver();
		if (observer.isAlive()) {
			observer.removeOnGlobalLayoutListener(this);
			observer.removeOnGlobalFocusChangeListener(this);
		}
	}

	public void setCompletions(List<String> completions, int position) {
		completionsAdapter.submitCompletions(completions, position);
	}

	public void updateVisibility() {
		var preferences = ShaderEditorApp.preferences;
		setVisible(preferences.showExtraKeys());
		insertTabView.setVisibility(
				getVisibility(preferences.doesShowInsertTab()));
	}

	public void setVisible(boolean visible) {
		extraKeysView.setVisibility(getVisibility(visible &&
				!inFind(extraKeysView.getRootView().findFocus())));
	}

	@Override
	public void onGlobalLayout() {
		var preferences = ShaderEditorApp.preferences;
		if (!preferences.autoHideExtraKeys()) {
			return;
		}
		if (!preferences.showExtraKeys()) {
			extraKeysView.setVisibility(View.GONE);
			return;
		}

		WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(extraKeysView);
		setVisible(insets != null &&
				insets.isVisible(WindowInsetsCompat.Type.ime()));
	}

	// The keys are for the code: they step aside while Find has the focus.
	@Override
	public void onGlobalFocusChanged(View oldFocus, View newFocus) {
		if (inFind(oldFocus) != inFind(newFocus)) {
			updateVisibility();
			onGlobalLayout();
		}
	}

	private static boolean inFind(View focus) {
		for (View view = focus; view != null;
				view = view.getParent() instanceof View parent ? parent : null) {
			if (view.getId() == R.id.find_bar) {
				return true;
			}
		}
		return false;
	}

	private static int getVisibility(boolean isVisible) {
		return isVisible ? View.VISIBLE : View.GONE;
	}
}
