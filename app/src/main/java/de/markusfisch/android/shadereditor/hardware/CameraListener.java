package de.markusfisch.android.shadereditor.hardware;

import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.SurfaceTexture;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;
import android.util.Size;
import android.view.Surface;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.camera.core.CameraInfoUnavailableException;
import androidx.camera.core.CameraSelector;
import androidx.camera.core.Preview;
import androidx.camera.lifecycle.ProcessCameraProvider;
import androidx.core.content.ContextCompat;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import com.google.common.util.concurrent.ListenableFuture;

import java.nio.FloatBuffer;
import java.util.concurrent.ExecutionException;

public class CameraListener {
	public final int facing;
	public final float[] addent = new float[]{0, 0};

	private final int cameraTextureId;

	@Nullable
	private SurfaceTexture surfaceTexture;
	@NonNull
	private final FloatBuffer orientationMatrix = FloatBuffer.allocate(4);

	@NonNull
	private final Context context;
	@NonNull
	private final Size frameSize;
	@Nullable
	private ProcessCameraProvider cameraProvider;
	@Nullable
	private Preview preview;
	private final int deviceRotation;
	private volatile boolean registered;

	public CameraListener(
			int cameraTextureId,
			int facing,
			int width,
			int height,
			int deviceRotation,
			@NonNull Context context) {
		this.cameraTextureId = cameraTextureId;
		this.facing = facing;
		this.context = context;
		this.frameSize = new Size(width, height);
		this.deviceRotation = deviceRotation;
		setOrientationAndFlip(deviceRotation);
	}

	@NonNull
	public FloatBuffer getOrientationMatrix() {
		return orientationMatrix;
	}

	public void register(@NonNull LifecycleOwner lifecycleOwner) {
		// Called by the renderer with its GL context current.
		SurfaceTexture texture = new SurfaceTexture(cameraTextureId);
		synchronized (this) {
			surfaceTexture = texture;
		}
		registered = true;
		Handler mainHandler = new Handler(Looper.getMainLooper());
		mainHandler.post(() -> {
			if (!registered ||
					!lifecycleOwner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED) ||
					ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) !=
							PackageManager.PERMISSION_GRANTED) {
				return;
			}
			ListenableFuture<ProcessCameraProvider> cameraProviderFuture =
					ProcessCameraProvider.getInstance(context);
			cameraProviderFuture.addListener(() -> {
				if (!registered ||
						!lifecycleOwner.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.STARTED)) {
					return;
				}
				try {
					cameraProvider = cameraProviderFuture.get();
					CameraSelector cameraSelector = new CameraSelector.Builder()
							.requireLensFacing(facing)
							.build();
					if (!cameraProvider.hasCamera(cameraSelector)) {
						Log.w("CameraListener", "Requested camera is unavailable");
						return;
					}
					preview = new Preview.Builder()
							.setTargetResolution(frameSize)
							.build();
					preview.setSurfaceProvider(surfaceRequest -> {
						if (!registered) {
							surfaceRequest.willNotProvideSurface();
							return;
						}
						Size size = surfaceRequest.getResolution();
						cropToView(size);
						texture.setDefaultBufferSize(size.getWidth(), size.getHeight());
						Surface surface = new Surface(texture);
						surfaceRequest.provideSurface(surface,
								ContextCompat.getMainExecutor(context),
								result -> surface.release());
					});
					cameraProvider.bindToLifecycle(lifecycleOwner, cameraSelector,
							preview);
				} catch (InterruptedException e) {
					Thread.currentThread().interrupt();
				} catch (ExecutionException | CameraInfoUnavailableException |
						IllegalArgumentException | SecurityException e) {
					Log.w("CameraListener", "Cannot open requested camera", e);
				}
			}, ContextCompat.getMainExecutor(context));
		});
	}

	public void unregister() {
		registered = false;
		Handler mainHandler = new Handler(Looper.getMainLooper());
		mainHandler.post(() -> {
			if (cameraProvider != null && preview != null) {
				cameraProvider.unbind(preview);
			}
			cameraProvider = null;
			preview = null;
			synchronized (this) {
				if (surfaceTexture != null) {
					surfaceTexture.release();
					surfaceTexture = null;
				}
			}
		});
	}

	public synchronized void update() {
		if (surfaceTexture != null) {
			surfaceTexture.updateTexImage();
		}
	}

	// Show the middle of the upright buffer that has the aspect ratio of
	// the view, as centerCrop does, instead of stretching all of it. The
	// back sensor sits at 90 degrees: the buffer is turned in portrait.
	private synchronized void cropToView(@NonNull Size buffer) {
		setOrientationAndFlip(deviceRotation);
		boolean turned = deviceRotation == Surface.ROTATION_0 ||
				deviceRotation == Surface.ROTATION_180;
		double upW = turned ? buffer.getHeight() : buffer.getWidth();
		double upH = turned ? buffer.getWidth() : buffer.getHeight();
		double viewRatio = (double) frameSize.getWidth() / frameSize.getHeight();
		float kx = (float) Math.min(1, viewRatio * upH / upW);
		float ky = (float) Math.min(1, upW / upH / viewRatio);
		float cx = (1 - kx) * .5f;
		float cy = (1 - ky) * .5f;
		float m0 = orientationMatrix.get(0);
		float m1 = orientationMatrix.get(1);
		float m2 = orientationMatrix.get(2);
		float m3 = orientationMatrix.get(3);
		orientationMatrix.put(0, m0 * kx).put(1, m1 * ky)
				.put(2, m2 * kx).put(3, m3 * ky);
		addent[0] += m0 * cx + m1 * cy;
		addent[1] += m2 * cx + m3 * cy;
	}

	private void setOrientationAndFlip(int deviceRotation) {
		switch (deviceRotation) {
			default:
			case Surface.ROTATION_0:
				orientationMatrix.put(new float[]{
						0f, -1f,
						-1f, 0f,
				});
				addent[0] = 1f;
				addent[1] = 1f;
				break;
			case Surface.ROTATION_90:
				orientationMatrix.put(new float[]{
						1f, 0f,
						0f, -1f,
				});
				addent[0] = 0f;
				addent[1] = 1f;
				break;
			case Surface.ROTATION_180:
				orientationMatrix.put(new float[]{
						0f, 1f,
						1f, 0f,
				});
				addent[0] = 0f;
				addent[1] = 0f;
				break;
			case Surface.ROTATION_270:
				orientationMatrix.put(new float[]{
						-1f, 0f,
						0f, 1f,
				});
				addent[0] = 1f;
				addent[1] = 0f;
				break;
		}
		orientationMatrix.rewind();
	}
}
