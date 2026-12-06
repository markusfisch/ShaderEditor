package de.markusfisch.android.shadereditor.adapter;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import de.markusfisch.android.shadereditor.R;

public class SamplesTest {
	@Test
	public void everyBundledSampleIsListedOnce() throws IllegalAccessException {
		Set<Integer> bundled = new HashSet<>();
		for (Field field : R.raw.class.getFields()) {
			if (field.getName().startsWith("sample_")) {
				bundled.add(field.getInt(null));
			}
		}
		Set<Integer> listed = new HashSet<>();
		for (Samples.Sample sample : Samples.ALL) {
			listed.add(sample.resId());
		}
		assertEquals(Samples.ALL.size(), listed.size());
		assertEquals(bundled, listed);
	}

	@Test
	public void everySectionHasSamples() {
		Set<Samples.Section> sections = new HashSet<>();
		for (Samples.Sample sample : Samples.ALL) {
			sections.add(sample.section());
		}
		assertEquals(Set.of(Samples.Section.values()), sections);
	}

	@Test
	public void samplesAreInLearningOrder() {
		List<Integer> order = new ArrayList<>();
		for (Samples.Section section : Samples.Section.values()) {
			for (Samples.Sample sample : Samples.ALL) {
				if (sample.section() == section) {
					order.add(sample.resId());
				}
			}
		}
		assertEquals(List.of(
				R.raw.sample_circles,
				R.raw.sample_touch,
				R.raw.sample_texture,
				R.raw.sample_gravity,
				R.raw.sample_orientation,
				R.raw.sample_battery,
				R.raw.sample_camera_back,
				R.raw.sample_game_of_life,
				R.raw.sample_cloudy_conway,
				R.raw.sample_electric_fade,
				R.raw.sample_swirl,
				R.raw.sample_gles_300), order);
	}
}
