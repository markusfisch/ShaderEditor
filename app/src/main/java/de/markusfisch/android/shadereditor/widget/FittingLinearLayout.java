package de.markusfisch.android.shadereditor.widget;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

public class FittingLinearLayout extends LinearLayout {
	public interface Fit {
		// Return true if a child was changed.
		boolean fit(@NonNull FittingLinearLayout layout);
	}

	@Nullable
	private Fit fit;

	public FittingLinearLayout(Context context, AttributeSet attrs) {
		super(context, attrs);
	}

	public void setFit(@Nullable Fit fit) {
		this.fit = fit;
		requestLayout();
	}

	@Override
	protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
		super.onMeasure(widthMeasureSpec, heightMeasureSpec);
		// Measure again so the change and the sizes that follow from it
		// come in the same layout.
		if (fit != null && fit.fit(this)) {
			super.onMeasure(widthMeasureSpec, heightMeasureSpec);
		}
	}
}
