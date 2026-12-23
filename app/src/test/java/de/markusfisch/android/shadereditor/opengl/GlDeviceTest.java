package de.markusfisch.android.shadereditor.opengl;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class GlDeviceTest {
	@Test
	public void acceptsSixSquareFaces() {
		assertEquals(1, GlDevice.cubemapSideLength(2, 3));
		assertEquals(512, GlDevice.cubemapSideLength(1024, 1536));
	}

	@Test
	public void rejectsWrongTextureTypeAndPartialFaces() {
		assertEquals(0, GlDevice.cubemapSideLength(512, 512));
		assertEquals(0, GlDevice.cubemapSideLength(1023, 1536));
		assertEquals(0, GlDevice.cubemapSideLength(1024, 1535));
		assertEquals(0, GlDevice.cubemapSideLength(1024, 1537));
		assertEquals(0, GlDevice.cubemapSideLength(0, 0));
	}
}
