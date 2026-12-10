package de.markusfisch.android.shadereditor.activity.managers;

import android.app.Activity;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Spinner;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

import de.markusfisch.android.shadereditor.R;
import de.markusfisch.android.shadereditor.opengl.ShaderError;
import de.markusfisch.android.shadereditor.opengl.ShaderRenderer;
import de.markusfisch.android.shadereditor.project.ShaderProjectSession;
import de.markusfisch.android.shadereditor.widget.ShaderView;

public class ShaderViewManager {
	public interface Listener {
		void onFramesPerSecond(int fps);

		void onInfoLog(@NonNull List<ShaderError> infoLog);

		void onQualityChanged(float quality);

		// The shader that is set now drew its first frame or will never
		// draw one. Invoked on the main thread.
		void onShaderSettled();

		// The renderer is about to load source, which may crash the app
		// right away.
		void onShaderLoading(@Nullable String source);
	}

	@NonNull
	private final ShaderView shaderView;
	@NonNull
	private final Spinner qualitySpinner;
	@NonNull
	private final Listener listener;
	@NonNull
	private float[] qualityValues;
	private float quality = 1f;
	private final Handler mainHandler = new Handler(Looper.getMainLooper());
	private int settledGeneration = -1;
	@Nullable
	private String shaderSource;

	public ShaderViewManager(@NonNull Activity activity,
			@NonNull ShaderView shaderView,
			@NonNull Spinner qualitySpinner,
			@NonNull Listener listener) {
		this.shaderView = shaderView;
		this.qualitySpinner = qualitySpinner;
		this.listener = listener;

		initQualitySpinner(activity);
		initShaderView();
	}

	public void onPause() {
		if (shaderView.getVisibility() == View.VISIBLE) {
			shaderView.onPause();
		}
		// What the renderer told before must not reach an activity that
		// is gone already, or count for the shader loaded on resume. The
		// GL thread is paused now and tells nothing more.
		mainHandler.removeCallbacksAndMessages(null);
	}

	public void onResume() {
		// The renderer loads the shader again when it resumes.
		settledGeneration = -1;
		if (shaderView.getVisibility() == View.VISIBLE) {
			listener.onShaderLoading(shaderSource);
			shaderView.onResume();
		}
	}

	public void setFragmentShader(@Nullable String src) {
		shaderSource = src;
		listener.onShaderLoading(src);
		shaderView.setFragmentShader(src, quality);
	}

	public void setProjectSession(@NonNull ShaderProjectSession projectSession) {
		setQuality(projectSession.getQuality());
		shaderSource = projectSession.getEntryPointSource();
		listener.onShaderLoading(shaderSource);
		shaderView.setFragmentShader(
				projectSession.getEntryPointSource(),
				projectSession.getQuality());
	}

	public void setVisibility(boolean visible) {
		shaderView.setVisibility(visible ? View.VISIBLE : View.GONE);
	}

	// What the renderer was given last.
	@Nullable
	public String getShaderSource() {
		return shaderSource;
	}

	public boolean hasShaderSettled() {
		return settledGeneration ==
				shaderView.getRenderer().getShaderGeneration();
	}

	// Null while paused, since no frame would be drawn to capture.
	@Nullable
	public byte[] getThumbnail() {
		return shaderView.isPaused()
				? null
				: shaderView.getRenderer().getThumbnail();
	}

	public void setQuality(float quality) {
		for (int i = 0; i < qualityValues.length; ++i) {
			if (qualityValues[i] == quality) {
				qualitySpinner.setSelection(i);
				this.quality = quality;
				return;
			}
		}
	}

	private void initShaderView() {
		shaderView.getRenderer().setOnRendererListener(new ShaderRenderer.OnRendererListener() {
			@Override
			public void onFramesPerSecond(int fps) {
				listener.onFramesPerSecond(fps);
			}

			@Override
			public void onInfoLog(@NonNull List<ShaderError> infoLog) {
				listener.onInfoLog(infoLog);
			}

			@Override
			public void onShaderSettled(int generation) {
				// A shader that was replaced in the meantime must not
				// count for the one that replaced it.
				mainHandler.post(() -> {
					settledGeneration = generation;
					if (hasShaderSettled()) {
						listener.onShaderSettled();
					}
				});
			}
		});
	}

	private void initQualitySpinner(@NonNull Activity activity) {
		String[] qualityStringValues =
				activity.getResources().getStringArray(R.array.quality_values);
		qualityValues = new float[qualityStringValues.length];
		for (int i = 0; i < qualityStringValues.length; ++i) {
			qualityValues[i] = Float.parseFloat(qualityStringValues[i]);
		}

		ArrayAdapter<CharSequence> adapter = ArrayAdapter.createFromResource(
				activity,
				R.array.quality_names,
				android.R.layout.simple_spinner_item);
		adapter.setDropDownViewResource(
				android.R.layout.simple_spinner_dropdown_item);
		qualitySpinner.setAdapter(adapter);
		// The spinner tells its selection on the first layout, which
		// would be the first entry and not the quality in use.
		setQuality(quality);
		qualitySpinner.setOnItemSelectedListener(new Spinner.OnItemSelectedListener() {
			@Override
			public void onItemSelected(AdapterView<?> parent, View view,
					int position, long id) {
				float q = qualityValues[position];
				if (q == quality) {
					return;
				}
				quality = q;
				// Refresh renderer with new quality; it loads the shader
				// again, so it has to settle again.
				shaderView.getRenderer().setQuality(quality);
				ShaderViewManager.this.onPause();
				ShaderViewManager.this.onResume();
				listener.onQualityChanged(quality);
			}

			@Override
			public void onNothingSelected(AdapterView<?> parent) {
			}
		});
	}
}
