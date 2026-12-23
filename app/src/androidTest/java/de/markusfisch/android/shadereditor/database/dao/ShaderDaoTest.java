package de.markusfisch.android.shadereditor.database.dao;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;

import de.markusfisch.android.shadereditor.database.DatabaseContract.ShaderColumns;

public class ShaderDaoTest {
	private final Context context = InstrumentationRegistry.getInstrumentation()
			.getTargetContext();

	@Test
	public void readsLargeShaderByIdAndAtRandom() {
		try (var helper = newDatabase()) {
			ShaderDao dao = new ShaderDao(helper, context);
			assertNull(dao.getRandomShader());
			String emptySource = "";
			String name = "large";
			long id = dao.insertShader(emptySource, name, null, 1f);
			assertTrue(id > 0);
			assertEquals(emptySource, dao.getShader(id).fragmentShader());
			String source = largeSource();
			dao.updateShader(id, source, null, .5f);
			var shader = dao.getShader(id);
			assertEquals(source, shader.fragmentShader());
			assertEquals(name, shader.name());
			assertEquals(.5f, shader.quality(), 0f);
			assertEquals(shader, dao.getRandomShader());
			dao.removeShader(id);
			assertNull(dao.getShader(id));
		}
	}

	@Test
	public void importsLargeShaderOnce() {
		try (var src = newDatabase(); var dst = newDatabase()) {
			String source = largeSource();
			assertTrue(new ShaderDao(src, context).insertShader(
					source, null, null, 1f) > 0);
			var table = ShaderDao.buildSchema(context);
			for (int i = 0; i < 2; ++i) {
				assertTrue(table.onImport(dst.getWritableDatabase(),
						src.getReadableDatabase()));
			}
			ShaderDao dao = new ShaderDao(dst, context);
			assertEquals(1, dao.getShaders(false).size());
			assertEquals(source, dao.getRandomShader().fragmentShader());
		}
	}

	@Test
	public void importsBackupWithoutNameOrQuality() {
		try (var src = SQLiteDatabase.create(null); var dst = newDatabase()) {
			String source = "source";
			src.execSQL("CREATE TABLE " + ShaderColumns.TABLE_NAME + " (" +
					ShaderColumns._ID + " INTEGER PRIMARY KEY," +
					ShaderColumns.FRAGMENT_SHADER + " TEXT," +
					ShaderColumns.THUMB + " BLOB," +
					ShaderColumns.CREATED + " TEXT," +
					ShaderColumns.MODIFIED + " TEXT)");
			src.execSQL("INSERT INTO " + ShaderColumns.TABLE_NAME +
					" VALUES (42, ?, NULL, '2020-01-01', '2020-01-02')",
					new Object[]{source});
			assertTrue(ShaderDao.buildSchema(context).onImport(
					dst.getWritableDatabase(), src));
			var shader = new ShaderDao(dst, context).getRandomShader();
			assertEquals(source, shader.fragmentShader());
			assertNull(shader.name());
			assertEquals(1f, shader.quality(), 0f);
		}
	}

	private static String largeSource() {
		return "// " + "x".repeat(3 * 1024 * 1024) +
				" \u00e4 \ud83c\udf0d\nvoid main() {}";
	}

	private SQLiteOpenHelper newDatabase() {
		return new SQLiteOpenHelper(context, null, null, 1) {
			@Override
			public void onCreate(SQLiteDatabase db) {
				ShaderDao.buildSchema(context).onCreate(db);
				db.delete(ShaderColumns.TABLE_NAME, null, null);
			}

			@Override
			public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
			}
		};
	}
}
