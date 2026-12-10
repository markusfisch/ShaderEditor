package de.markusfisch.android.shadereditor.opengl;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.content.Context;
import android.hardware.display.DisplayManager;
import android.opengl.GLES20;
import android.opengl.GLSurfaceView;
import android.os.Build;
import android.view.Display;
import android.view.MotionEvent;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.Collections;
import java.util.List;

import javax.microedition.khronos.egl.EGLConfig;
import javax.microedition.khronos.opengles.GL10;

public class ShaderRenderer implements GLSurfaceView.Renderer {
	public interface OnRendererListener {
		void onInfoLog(@NonNull List<ShaderError> error);

		void onFramesPerSecond(int fps);

		// The GPU ran the first frame of the shader of this generation,
		// or it will never draw one.
		default void onShaderSettled(int generation) {
		}
	}

	public static final String UNIFORM_BACKBUFFER = "backbuffer";
	public static final String UNIFORM_BATTERY = "battery";
	public static final String UNIFORM_CAMERA_ADDENT = "cameraAddent";
	public static final String UNIFORM_CAMERA_BACK = "cameraBack";
	public static final String UNIFORM_CAMERA_FRONT = "cameraFront";
	public static final String UNIFORM_CAMERA_ORIENTATION = "cameraOrientation";
	public static final String UNIFORM_DATE = "date";
	public static final String UNIFORM_DAYTIME = "daytime";
	public static final String UNIFORM_FRAME_NUMBER = "frame";
	public static final String UNIFORM_FTIME = "ftime";
	public static final String UNIFORM_GRAVITY = "gravity";
	public static final String UNIFORM_GYROSCOPE = "gyroscope";
	public static final String UNIFORM_LAST_NOTIFICATION_TIME = "lastNotificationTime";
	public static final String UNIFORM_LIGHT = "light";
	public static final String UNIFORM_LINEAR = "linear";
	public static final String UNIFORM_MAGNETIC = "magnetic";
	public static final String UNIFORM_MOUSE = "mouse";
	public static final String UNIFORM_NIGHT_MODE = "nightMode";
	public static final String UNIFORM_NOTIFICATION_COUNT = "notificationCount";
	public static final String UNIFORM_OFFSET = "offset";
	public static final String UNIFORM_ORIENTATION = "orientation";
	public static final String UNIFORM_INCLINATION = "inclination";
	public static final String UNIFORM_INCLINATION_MATRIX = "inclinationMatrix";
	public static final String UNIFORM_POINTERS = "pointers";
	public static final String UNIFORM_POINTER_COUNT = "pointerCount";
	public static final String UNIFORM_POSITION = "position";
	public static final String UNIFORM_POWER_CONNECTED = "powerConnected";
	public static final String UNIFORM_PRESSURE = "pressure";
	public static final String UNIFORM_PROXIMITY = "proximity";
	public static final String UNIFORM_RESOLUTION = "resolution";
	public static final String UNIFORM_ROTATION_MATRIX = "rotationMatrix";
	public static final String UNIFORM_ROTATION_VECTOR = "rotationVector";
	public static final String UNIFORM_RUNTIME = "runtime";
	public static final String UNIFORM_SECOND = "second";
	public static final String UNIFORM_START_RANDOM = "startRandom";
	public static final String UNIFORM_SUB_SECOND = "subsecond";
	public static final String UNIFORM_TIME = "time";
	public static final String UNIFORM_MEDIA_VOLUME = "mediaVolume";
	public static final String UNIFORM_MIC_AMPLITUDE = "micAmplitude";
	public static final String UNIFORM_TOUCH = "touch";
	public static final String UNIFORM_TOUCH_START = "touchStart";

	private static final int MAX_TEXTURES = 32;
	private static final long FPS_UPDATE_FREQUENCY_NS = 200000000L;
	private static final float NS_PER_SECOND = 1000000000f;
	private static final float DEFAULT_REFRESH_RATE = 60f;

	private final GlDevice device = new GlDevice(MAX_TEXTURES);
	private final RendererProgramManager programManager =
			new RendererProgramManager(MAX_TEXTURES);
	private final ShaderRenderPipeline renderPipeline =
			new ShaderRenderPipeline(device, Mesh.fullScreenQuad());
	private final BuiltinUniforms builtinUniforms;
	private final Context context;
	private final Object thumbnailLock = new Object();

	@Nullable
	private OnRendererListener onRendererListener;
	@NonNull
	private BuiltinUniforms.SurfaceState surfaceState =
			BuiltinUniforms.SurfaceState.empty();
	private volatile int shaderGeneration;
	private int loadedGeneration;
	private boolean settled = true;
	private boolean drewFrame;
	private long lastRender;
	@Nullable
	private byte[] thumbnail;
	private boolean captureThumbnail;
	private volatile long nextFpsUpdate;
	private volatile float sum;
	private volatile float samples;
	private volatile int lastFps;
	private volatile float refreshRate = DEFAULT_REFRESH_RATE;

	public ShaderRenderer(Context context) {
		this.context = context;
		builtinUniforms = new BuiltinUniforms(context);
	}

	public void setVersion(int version) {
		programManager.setVersion(version);
	}

	public void setFragmentShader(String source, float quality) {
		builtinUniforms.setRuntimeNanos(0);
		setQuality(quality);
		programManager.setFragmentShader(source);
		resetFps();
		++shaderGeneration;
	}

	// A new one for every shader that is set.
	public int getShaderGeneration() {
		return shaderGeneration;
	}

	public long getRuntimeNanos() {
		return builtinUniforms.getRuntimeNanos();
	}

	public void setRuntimeNanos(long nanos) {
		builtinUniforms.setRuntimeNanos(nanos);
	}

	public void setQuality(float quality) {
		builtinUniforms.setQuality(quality);
	}

	public void setOnRendererListener(OnRendererListener listener) {
		onRendererListener = listener;
	}

	@Override
	public void onSurfaceCreated(GL10 gl, EGLConfig config) {
		device.resetState();
		device.disable(GLES20.GL_CULL_FACE);
		device.disable(GLES20.GL_BLEND);
		device.disable(GLES20.GL_DEPTH_TEST);
		device.setClearColor(0f, 0f, 0f, 1f);

		discardContextResources();
		var thumbnailErrors = renderPipeline.createContextResources();
		if (!thumbnailErrors.isEmpty()) {
			submitErrors(thumbnailErrors);
		}

		loadedGeneration = shaderGeneration;
		settled = false;
		drewFrame = false;
		if (programManager.hasPreparedShader()) {
			resetFps();
			var reloadResult = programManager.reload(context, device);
			submitErrors(reloadResult.textureErrors());
			if (reloadResult.succeeded()) {
				submitErrors(Collections.emptyList());
				builtinUniforms.configure(
						device,
						programManager.getMainProgram(),
						programManager.getFTimeMax(),
						programManager.getTextureResources());
				return;
			}
			if (!reloadResult.programErrors().isEmpty()) {
				submitErrors(reloadResult.programErrors());
			}
		}
		settle();
	}

	@Override
	public void onSurfaceChanged(GL10 gl, int width, int height) {
		long now = System.nanoTime();
		lastRender = now;
		refreshRate = getRefreshRate(context);
		surfaceState = builtinUniforms.updateSurface(width, height, now);
		if (surfaceState.renderTargetsChanged()) {
			renderPipeline.releaseTargets();
		}

		resetFps();
	}

	@Override
	public void onDrawFrame(GL10 gl) {
		var surfaceProgram = programManager.getSurfaceProgram();
		var mainProgram = programManager.getMainProgram();
		var surfaceBindings = programManager.getSurfaceBindings();
		if (surfaceProgram == null ||
				mainProgram == null ||
				surfaceBindings == null) {
			device.clear(GLES20.GL_COLOR_BUFFER_BIT |
					GLES20.GL_DEPTH_BUFFER_BIT);
			cancelCaptureThumbnail();
			return;
		}

		if (!renderPipeline.hasTargets()) {
			var targetErrors = renderPipeline.ensureTargets(
					context,
					surfaceState.renderWidth(),
					surfaceState.renderHeight(),
					programManager.getBackBufferParameters());
			if (!targetErrors.isEmpty()) {
				submitErrors(targetErrors);
			}
			if (!renderPipeline.hasTargets()) {
				// It cannot draw, so it cannot crash.
				settle();
				cancelCaptureThumbnail();
				return;
			}
		}

		var frame = builtinUniforms.beginFrame(renderPipeline.getBackTexture());
		if (frame == null) {
			device.clear(GLES20.GL_COLOR_BUFFER_BIT |
					GLES20.GL_DEPTH_BUFFER_BIT);
			cancelCaptureThumbnail();
			return;
		}

		// Swapping, after onDrawFrame() returned, only queues the first
		// frame, so wait until the GPU has run it. This blocks once.
		if (drewFrame && !settled) {
			device.finish();
			settle();
		}

		renderPipeline.renderMainPass(frame.bindings(), mainProgram);
		renderPipeline.renderSurfacePass(
				surfaceBindings,
				surfaceProgram,
				frame.surfaceWidth(),
				frame.surfaceHeight());
		captureThumbnail();
		renderPipeline.swapTargets();
		drewFrame = true;

		if (onRendererListener != null) {
			updateFps(frame.now());
		}

		builtinUniforms.endFrame();
	}

	public void unregisterListeners() {
		builtinUniforms.release();
	}

	public void touchAt(MotionEvent e) {
		builtinUniforms.updateTouch(e);
	}

	public void setOffset(float x, float y) {
		builtinUniforms.updateOffset(x, y);
	}

	// Null if no frame was drawn in time, rather than an older image.
	@Nullable
	public byte[] getThumbnail() {
		synchronized (thumbnailLock) {
			thumbnail = null;
			captureThumbnail = true;
			try {
				thumbnailLock.wait(1000);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			captureThumbnail = false;
			return thumbnail;
		}
	}

	private void resetFps() {
		sum = 0;
		samples = 0;
		lastFps = 0;
		nextFpsUpdate = 0;
	}

	private void settle() {
		if (!settled) {
			settled = true;
			if (onRendererListener != null) {
				onRendererListener.onShaderSettled(loadedGeneration);
			}
		}
	}

	private void submitErrors(@NonNull List<ShaderError> errors) {
		if (onRendererListener != null) {
			onRendererListener.onInfoLog(errors);
		}
	}

	private void discardContextResources() {
		builtinUniforms.clearConfiguration();
		renderPipeline.discardContextResources();
		programManager.discardContextResources();
	}

	private void captureThumbnail() {
		synchronized (thumbnailLock) {
			var surfaceBindings = programManager.getSurfaceBindings();
			var surfaceProgram = programManager.getSurfaceProgram();
			if (captureThumbnail &&
					surfaceBindings != null &&
					surfaceProgram != null) {
				thumbnail = renderPipeline.captureThumbnail(
						surfaceBindings,
						surfaceProgram);
				captureThumbnail = false;
				thumbnailLock.notifyAll();
			}
		}
	}

	private void cancelCaptureThumbnail() {
		synchronized (thumbnailLock) {
			if (captureThumbnail) {
				captureThumbnail = false;
				thumbnailLock.notifyAll();
			}
		}
	}

	private void updateFps(long now) {
		long delta = now - lastRender;

		synchronized (this) {
			sum += Math.min(NS_PER_SECOND / delta, refreshRate);

			if (++samples > 0xffff) {
				sum = sum / samples;
				samples = 1;
			}
		}

		if (now > nextFpsUpdate) {
			int fps = Math.round(sum / samples);
			if (fps != lastFps && onRendererListener != null) {
				onRendererListener.onFramesPerSecond(fps);
				lastFps = fps;
			}
			nextFpsUpdate = now + FPS_UPDATE_FREQUENCY_NS;
		}

		lastRender = now;
	}

	private static float getRefreshRate(Context context) {
		float refreshRate = DEFAULT_REFRESH_RATE;
		if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
			Display display = getDisplay(context);
			if (display != null && display.getMode() != null) {
				refreshRate = display.getMode().getRefreshRate();
			}
		} else {
			WindowManager windowManager = (WindowManager) context
					.getSystemService(Context.WINDOW_SERVICE);
			if (windowManager != null) {
				refreshRate = windowManager.getDefaultDisplay()
						.getRefreshRate();
			}
		}
		return refreshRate > 0f ? refreshRate : DEFAULT_REFRESH_RATE;
	}

	@SuppressLint("UseRequiresApi")
	@TargetApi(Build.VERSION_CODES.R)
	private static Display getDisplay(Context context) {
		try {
			return context.getDisplay();
		} catch (UnsupportedOperationException e) {
			// Fall through. Thrown when the context isn't associated
			// with a display.
		}
		DisplayManager displayManager = context.getSystemService(
				DisplayManager.class);
		if (displayManager == null) {
			return null;
		}
		return displayManager.getDisplay(Display.DEFAULT_DISPLAY);
	}
}
