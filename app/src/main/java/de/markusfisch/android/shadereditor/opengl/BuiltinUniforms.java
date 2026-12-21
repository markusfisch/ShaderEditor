package de.markusfisch.android.shadereditor.opengl;

import android.content.Context;
import android.hardware.display.DisplayManager;
import android.opengl.GLES20;
import android.os.Handler;
import android.os.Looper;
import android.view.Display;
import android.view.MotionEvent;
import android.view.WindowManager;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

final class BuiltinUniforms {
	record SurfaceState(int renderWidth, int renderHeight, boolean renderTargetsChanged) {
		@NonNull
		static SurfaceState empty() {
			return new SurfaceState(0, 0, false);
		}
	}

	record PreparedFrame(
			@NonNull ProgramBindings bindings,
			int surfaceWidth,
			int surfaceHeight,
			long now) {
	}

	private static final float NS_PER_SECOND = 1000000000f;
	private static final float DEFAULT_FTIME_MAX = 3f;
	private static final int MAX_POINTERS = 10;

	private final RuntimeClock runtimeClock = new RuntimeClock();
	private final float[] surfaceResolution = new float[]{0, 0};
	private final float[] resolution = new float[]{0, 0};
	private final float[] touch = new float[]{0, 0};
	private final float[] touchStart = new float[]{0, 0};
	private final float[] mouse = new float[]{0, 0};
	private final float[] shaderToyMouse = new float[]{0, 0, 0, 0};
	private final float[] pointers = new float[MAX_POINTERS * 3];
	private final float[] offset = new float[]{0, 0};
	private final DeviceRotation turn = new DeviceRotation();
	private final DisplayManager.DisplayListener displayListener =
			new DisplayManager.DisplayListener() {
				@Override
				public void onDisplayAdded(int displayId) {
				}

				@Override
				public void onDisplayRemoved(int displayId) {
				}

				@Override
				public void onDisplayChanged(int displayId) {
					if (displayId == Display.DEFAULT_DISPLAY) {
						turn.record(getDeviceRotation(context));
					}
				}
			};
	@NonNull
	private final Context context;
	@NonNull
	private final BuiltinSensorUniforms sensorUniforms;
	@NonNull
	private final BuiltinSystemUniforms systemUniforms;
	@NonNull
	private final BuiltinCameraUniforms cameraUniforms;

	@Nullable
	private ProgramBindings programBindings;
	@NonNull
	private ShaderTextureResources textureResources =
			ShaderTextureResources.empty();
	private int pointerCount;
	private int frameNum;
	private long startTime;
	private float fTimeMax = DEFAULT_FTIME_MAX;
	private float quality = 1f;
	private float startRandom;
	private boolean hasShaderToyMouse;
	private boolean touchBegan;

	BuiltinUniforms(@NonNull Context context) {
		this.context = context;
		sensorUniforms = new BuiltinSensorUniforms(context);
		systemUniforms = new BuiltinSystemUniforms(context);
		cameraUniforms = new BuiltinCameraUniforms(context);
	}

	long getRuntimeNanos() {
		return runtimeClock.getElapsedNanos();
	}

	void setRuntimeNanos(long nanos) {
		runtimeClock.setElapsedNanos(nanos);
	}

	void setQuality(float quality) {
		this.quality = quality;
	}

	void configure(
			@NonNull GlDevice device,
			@NonNull GlProgram program,
			float fTimeMax,
			@NonNull ShaderTextureResources textureResources) {
		releaseModules();
		this.fTimeMax = fTimeMax;
		this.textureResources = textureResources;
		programBindings = new ProgramBindings(program);
		hasShaderToyMouse = device.getUniformType(program,
				ShaderRenderer.UNIFORM_MOUSE) == GLES20.GL_FLOAT_VEC4;

		sensorUniforms.configure(device, program);
		systemUniforms.configure(device, program);
		cameraUniforms.configure(device, program, textureResources);
		var displays = (DisplayManager) context.getSystemService(
				Context.DISPLAY_SERVICE);
		if (displays != null) {
			displays.registerDisplayListener(
					displayListener,
					new Handler(Looper.getMainLooper()));
		}
	}

	@NonNull
	SurfaceState updateSurface(int width, int height, long now) {
		runtimeClock.pause();
		startTime = now;
		startRandom = (float) Math.random();
		frameNum = 0;

		surfaceResolution[0] = width;
		surfaceResolution[1] = height;
		int deviceRotation = turn.reset(getDeviceRotation(context));
		sensorUniforms.setDeviceRotation(deviceRotation);

		float w = Math.round(width * quality);
		float h = Math.round(height * quality);
		boolean resolutionChanged = w != resolution[0] || h != resolution[1];
		resolution[0] = w;
		resolution[1] = h;

		cameraUniforms.updateSurface(
				(int) resolution[0],
				(int) resolution[1],
				deviceRotation);
		return new SurfaceState(
				(int) resolution[0],
				(int) resolution[1],
				resolutionChanged);
	}

	void updateTouch(@NonNull MotionEvent e) {
		float x = e.getX() * quality;
		float y = e.getY() * quality;

		touch[0] = x;
		touch[1] = resolution[1] - y;

		mouse[0] = x / resolution[0];
		mouse[1] = 1 - y / resolution[1];
		shaderToyMouse[0] = touch[0];
		shaderToyMouse[1] = touch[1];

		switch (e.getActionMasked()) {
			case MotionEvent.ACTION_DOWN:
				touchStart[0] = touch[0];
				touchStart[1] = touch[1];
				shaderToyMouse[2] = touch[0];
				touchBegan = true;
				break;
			case MotionEvent.ACTION_UP:
			case MotionEvent.ACTION_CANCEL:
				shaderToyMouse[2] = -Math.abs(shaderToyMouse[2]);
				pointerCount = 0;
				return;
			default:
				break;
		}

		pointerCount = Math.min(e.getPointerCount(), pointers.length / 3);
		for (int i = 0, pointerOffset = 0; i < pointerCount; ++i) {
			pointers[pointerOffset++] = e.getX(i) * quality;
			pointers[pointerOffset++] = resolution[1] - e.getY(i) * quality;
			pointers[pointerOffset++] = e.getTouchMajor(i);
		}
	}

	void updateOffset(float x, float y) {
		offset[0] = x;
		offset[1] = y;
	}

	@Nullable
	PreparedFrame beginFrame(@Nullable GlTexture2D backBufferTexture) {
		var bindings = programBindings;
		if (bindings == null) {
			return null;
		}

		// A turn from one landscape to the other does not change the
		// surface, so the renderer is not told about it.
		int rotation = turn.take();
		if (rotation >= 0) {
			sensorUniforms.setDeviceRotation(rotation);
			cameraUniforms.updateSurface(
					(int) resolution[0],
					(int) resolution[1],
					rotation);
		}

		long now = System.nanoTime();
		float delta = (now - startTime) / NS_PER_SECOND;

		bindings.clear();
		bindFrameUniforms(bindings, delta);
		bindings.setFloat(ShaderRenderer.UNIFORM_RUNTIME,
				(float) (runtimeClock.advance(now) / 1000000000.0));
		systemUniforms.apply(bindings, now);
		sensorUniforms.apply(bindings);
		if (backBufferTexture != null) {
			bindings.setTexture(ShaderRenderer.UNIFORM_BACKBUFFER, backBufferTexture);
		}
		cameraUniforms.apply(bindings);
		textureResources.applyTo(bindings);

		return new PreparedFrame(
				bindings,
				(int) surfaceResolution[0],
				(int) surfaceResolution[1],
				now);
	}

	void endFrame() {
		++frameNum;
	}

	void clearConfiguration() {
		runtimeClock.pause();
		fTimeMax = DEFAULT_FTIME_MAX;
		textureResources = ShaderTextureResources.empty();
		programBindings = null;
	}

	void release() {
		releaseModules();
		clearConfiguration();
	}

	private void bindFrameUniforms(
			@NonNull ProgramBindings bindings,
			float delta) {
		bindings.setFloat(ShaderRenderer.UNIFORM_TIME, delta);
		bindings.setInt(ShaderRenderer.UNIFORM_SECOND, (int) delta);
		bindings.setFloat(
				ShaderRenderer.UNIFORM_SUB_SECOND,
				delta - (int) delta);
		bindings.setInt(ShaderRenderer.UNIFORM_FRAME_NUMBER, frameNum);
		bindings.setFloat(
				ShaderRenderer.UNIFORM_FTIME,
				((delta % fTimeMax) / fTimeMax * 2f - 1f));
		bindings.setFloat2(ShaderRenderer.UNIFORM_RESOLUTION, resolution);
		bindings.setFloat2(ShaderRenderer.UNIFORM_TOUCH, touch);
		bindings.setFloat2(ShaderRenderer.UNIFORM_TOUCH_START, touchStart);
		// As on ShaderToy, w is positive only in the frame a touch began.
		if (touchBegan) {
			touchBegan = false;
			shaderToyMouse[3] = touchStart[1];
		} else {
			shaderToyMouse[3] = -touchStart[1];
		}
		if (hasShaderToyMouse) {
			bindings.setFloat4(ShaderRenderer.UNIFORM_MOUSE, shaderToyMouse);
		} else {
			bindings.setFloat2(ShaderRenderer.UNIFORM_MOUSE, mouse);
		}
		bindings.setInt(ShaderRenderer.UNIFORM_POINTER_COUNT, pointerCount);
		if (pointerCount > 0) {
			bindings.setFloat3(
					ShaderRenderer.UNIFORM_POINTERS,
					pointerCount,
					pointers);
		}
		bindings.setFloat2(ShaderRenderer.UNIFORM_OFFSET, offset);
		bindings.setFloat(ShaderRenderer.UNIFORM_START_RANDOM, startRandom);
	}

	private void releaseModules() {
		var displays = (DisplayManager) context.getSystemService(
				Context.DISPLAY_SERVICE);
		if (displays != null) {
			displays.unregisterDisplayListener(displayListener);
		}
		sensorUniforms.release();
		systemUniforms.release();
		cameraUniforms.release();
	}

	private static int getDeviceRotation(@NonNull Context context) {
		WindowManager windowManager = (WindowManager) context.getSystemService(
				Context.WINDOW_SERVICE);
		if (windowManager == null) {
			return 0;
		}

		return windowManager.getDefaultDisplay().getRotation();
	}
}
