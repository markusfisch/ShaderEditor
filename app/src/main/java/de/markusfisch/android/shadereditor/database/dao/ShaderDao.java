package de.markusfisch.android.shadereditor.database.dao;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.DatabaseUtils;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;
import android.os.Build;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import org.jetbrains.annotations.Contract;

import java.io.IOException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

import de.markusfisch.android.shadereditor.R;
import de.markusfisch.android.shadereditor.database.DataRecords;
import de.markusfisch.android.shadereditor.database.DatabaseContract.ShaderColumns;
import de.markusfisch.android.shadereditor.database.DatabaseTable;
import de.markusfisch.android.shadereditor.resource.Resources;

public class ShaderDao {
	@NonNull
	private final SQLiteOpenHelper dbHelper;
	@NonNull
	private final Context appContext;

	public ShaderDao(@NonNull SQLiteOpenHelper dbHelper, @NonNull Context context) {
		this.dbHelper = dbHelper;
		this.appContext = context;
	}

	// region Public API
	@Nullable
	public DataRecords.Shader getShader(long id) {
		return readShader(" WHERE " + ShaderColumns._ID + " = ?",
				new String[]{String.valueOf(id)});
	}

	public List<DataRecords.ShaderInfo> getShaders(boolean sortByLastModification) {
		List<DataRecords.ShaderInfo> shaders = new ArrayList<>();
		String query =
				"SELECT " + ShaderColumns._ID + "," + ShaderColumns.THUMB + "," + ShaderColumns.NAME + "," + ShaderColumns.MODIFIED +
						" FROM " + ShaderColumns.TABLE_NAME + " ORDER BY " + (sortByLastModification ?
						ShaderColumns.MODIFIED + " DESC" :
						ShaderColumns._ID);

		SQLiteDatabase db = dbHelper.getReadableDatabase();
		try (var cursor = db.rawQuery(query, null)) {
			if (cursor.moveToFirst()) {
				do {
					shaders.add(new DataRecords.ShaderInfo(
							CursorHelpers.getLong(cursor, ShaderColumns._ID),
							CursorHelpers.getString(cursor, ShaderColumns.NAME),
							CursorHelpers.getString(cursor,
									ShaderColumns.MODIFIED),
							CursorHelpers.getBlob(cursor, ShaderColumns.THUMB)));
				} while (cursor.moveToNext());
			}
		}
		return shaders;
	}

	@Nullable
	public DataRecords.Shader getRandomShader() {
		return readShader(" ORDER BY RANDOM() LIMIT 1", null);
	}

	@Nullable
	private DataRecords.Shader readShader(String clause, @Nullable String[] args) {
		String query = "SELECT " + ShaderColumns._ID + "," + ShaderColumns.NAME +
				"," + ShaderColumns.MODIFIED + "," + ShaderColumns.QUALITY +
				" FROM " + ShaderColumns.TABLE_NAME + clause;
		SQLiteDatabase db = dbHelper.getReadableDatabase();
		// Read metadata and source from the same snapshot.
		if (Build.VERSION.SDK_INT >= 35) {
			db.beginTransactionReadOnly();
		} else {
			db.beginTransactionNonExclusive();
		}
		try (Cursor cursor = db.rawQuery(query, args)) {
			DataRecords.Shader shader = null;
			if (cursor.moveToFirst()) {
				long id = CursorHelpers.getLong(cursor, ShaderColumns._ID);
				shader = new DataRecords.Shader(id, readSource(db, id),
						CursorHelpers.getString(cursor, ShaderColumns.NAME),
						CursorHelpers.getString(cursor, ShaderColumns.MODIFIED),
						CursorHelpers.getFloat(cursor, ShaderColumns.QUALITY));
			}
			db.setTransactionSuccessful();
			return shader;
		} finally {
			db.endTransaction();
		}
	}

	// A scalar query reads the text directly, even when it is too large
	// to fit in a CursorWindow.
	private static String readSource(SQLiteDatabase db, long id) {
		return DatabaseUtils.stringForQuery(db,
				"SELECT " + ShaderColumns.FRAGMENT_SHADER +
						" FROM " + ShaderColumns.TABLE_NAME +
						" WHERE " + ShaderColumns._ID + " = ?",
				new String[]{String.valueOf(id)});
	}

	@Nullable
	public byte[] getThumbnail(long id) {
		SQLiteDatabase db = dbHelper.getReadableDatabase();
		try (var cursor = db.query(
				ShaderColumns.TABLE_NAME,
				new String[]{ShaderColumns.THUMB},
				ShaderColumns._ID + " = ?",
				new String[]{String.valueOf(id)},
				null, null, null)) {
			if (cursor != null && cursor.moveToFirst()) {
				return CursorHelpers.getBlob(cursor, ShaderColumns.THUMB);
			}
		}
		return null;
	}

	public long getFirstShaderId() {
		SQLiteDatabase db = dbHelper.getReadableDatabase();
		try (var cursor =
				db.rawQuery("SELECT " + ShaderColumns._ID + " FROM " + ShaderColumns.TABLE_NAME + " ORDER BY "
						+ ShaderColumns._ID + " LIMIT 1", null)) {
			if (cursor != null && cursor.moveToFirst()) {
				return CursorHelpers.getLong(cursor, ShaderColumns._ID);
			}
		}
		return 0;
	}

	public long insertShaderFromResource(@NonNull Context context, @Nullable String name,
			int sourceId, int thumbId,
			float quality) {
		try {
			return insertShader(
					Resources.loadRawResource(context, sourceId),
					name,
					Resources.loadBitmapResource(context, thumbId),
					quality);
		} catch (IOException e) {
			return 0;
		}
	}

	public long insertNewShader() {
		return insertShaderFromResource(
				appContext,
				null,
				R.raw.new_shader,
				R.drawable.thumbnail_new_shader,
				1f);
	}

	public long insertShader(@NonNull String shader, @Nullable String name,
			@Nullable byte[] thumbnail, float quality) {
		SQLiteDatabase db = dbHelper.getWritableDatabase();
		return insertShader(db, shader, name, thumbnail, quality);
	}

	public void updateShader(long id, @Nullable String shader, @Nullable byte[] thumbnail,
			float quality) {
		SQLiteDatabase db = dbHelper.getWritableDatabase();
		var cv = new ContentValues();
		cv.put(ShaderColumns.MODIFIED, currentTime());
		cv.put(ShaderColumns.QUALITY, quality);
		if (shader != null) {
			cv.put(ShaderColumns.FRAGMENT_SHADER, shader);
		}
		if (thumbnail != null) {
			cv.put(ShaderColumns.THUMB, thumbnail);
		}
		db.update(ShaderColumns.TABLE_NAME, cv,
				ShaderColumns._ID + " = ?",
				new String[]{String.valueOf(id)});
	}

	public void updateShaderName(long id, @NonNull String name) {
		SQLiteDatabase db = dbHelper.getWritableDatabase();
		var cv = new ContentValues();
		cv.put(ShaderColumns.NAME, name);
		db.update(ShaderColumns.TABLE_NAME, cv,
				ShaderColumns._ID + " = ?",
				new String[]{String.valueOf(id)});
	}

	public void removeShader(long id) {
		SQLiteDatabase db = dbHelper.getWritableDatabase();
		db.delete(ShaderColumns.TABLE_NAME,
				ShaderColumns._ID + " = ?",
				new String[]{String.valueOf(id)});
	}
	// endregion

	// region Package-private static helpers
	static long insertShader(@NonNull SQLiteDatabase db, @NonNull String shader,
			@Nullable String name,
			@Nullable byte[] thumbnail,
			float quality) {
		String now = currentTime();
		var cv = new ContentValues();
		cv.put(ShaderColumns.FRAGMENT_SHADER, shader);
		cv.put(ShaderColumns.THUMB, thumbnail);
		cv.put(ShaderColumns.NAME, name);
		cv.put(ShaderColumns.CREATED, now);
		cv.put(ShaderColumns.MODIFIED, now);
		cv.put(ShaderColumns.QUALITY, quality);
		return db.insert(ShaderColumns.TABLE_NAME, null, cv);
	}

	public static long insertShader(
			@NonNull SQLiteDatabase db,
			@NonNull String shader,
			@Nullable String name,
			@NonNull String created,
			@NonNull String modified,
			@Nullable byte[] thumbnail,
			float quality) {
		ContentValues cv = new ContentValues();
		cv.put(ShaderColumns.FRAGMENT_SHADER, shader);
		cv.put(ShaderColumns.THUMB, thumbnail);
		cv.put(ShaderColumns.NAME, name);
		cv.put(ShaderColumns.CREATED, created);
		cv.put(ShaderColumns.MODIFIED, modified);
		cv.put(ShaderColumns.QUALITY, quality);
		return db.insert(ShaderColumns.TABLE_NAME, null, cv);
	}

	private static void addShaderNames(@NonNull SQLiteDatabase db) {
		db.execSQL("ALTER TABLE " + ShaderColumns.TABLE_NAME + " ADD COLUMN " + ShaderColumns.NAME + " TEXT;");
	}

	private static void addShadersQuality(@NonNull SQLiteDatabase db) {
		db.execSQL("ALTER TABLE " + ShaderColumns.TABLE_NAME + " ADD COLUMN " + ShaderColumns.QUALITY + " REAL;");
		db.execSQL("UPDATE " + ShaderColumns.TABLE_NAME + " SET " + ShaderColumns.QUALITY + " = " +
				"1;");
	}
	// endregion

	// region Private helpers
	@NonNull
	private static String currentTime() {
		return new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date());
	}
	// endregion

	@NonNull
	@Contract("_ -> new")
	public static DatabaseTable buildSchema(@NonNull Context context) {
		return new DatabaseTable() {
			@Override
			public void onCreate(@NonNull SQLiteDatabase db) {
				createShadersTable(db);
			}

			@Override
			public void onUpgrade(@NonNull SQLiteDatabase db, int oldVersion, int newVersion) {
				if (oldVersion < 3) {
					addShadersQuality(db);
				}
				if (oldVersion < 5) {
					addShaderNames(db);
				}
			}

			@Override
			public boolean onImport(@NonNull SQLiteDatabase intoDb,
					@NonNull SQLiteDatabase fromDb) {
				return importShaders(intoDb, fromDb);
			}

			private void createShadersTable(@NonNull SQLiteDatabase db) {
				db.execSQL("CREATE TABLE " + ShaderColumns.TABLE_NAME + " (" +
						ShaderColumns._ID + " INTEGER PRIMARY KEY " +
						"AUTOINCREMENT," +
						ShaderColumns.FRAGMENT_SHADER + " TEXT NOT NULL," +
						ShaderColumns.THUMB + " BLOB," +
						ShaderColumns.NAME + " TEXT," +
						ShaderColumns.CREATED + " DATETIME," +
						ShaderColumns.MODIFIED + " DATETIME," +
						ShaderColumns.QUALITY + " REAL);");
				insertInitialShaders(db);
			}

			private void insertInitialShaders(SQLiteDatabase db) {
				try {
					String defaultShader = Resources.loadRawResource(context,
							R.raw.default_shader);
					var defaultThumb = Resources.loadBitmapResource(context,
							R.drawable.thumbnail_default);
					insertShader(db,
							defaultShader,
							context.getString(R.string.default_shader),
							defaultThumb,
							1f);
				} catch (IOException e) {
					// This should not happen with packaged resources.
					Toast.makeText(context, "Failed to load initial shaders", Toast.LENGTH_SHORT).show();
				}
			}
		};
	}

	private static boolean importShaders(
			SQLiteDatabase dst,
			SQLiteDatabase src) {
		String projection = ShaderColumns._ID + "," + ShaderColumns.THUMB +
				"," + ShaderColumns.CREATED + "," + ShaderColumns.MODIFIED;
		// Older backups may lack the name or quality column.
		try (Cursor columns = src.rawQuery("SELECT * FROM " +
				ShaderColumns.TABLE_NAME + " LIMIT 0", null)) {
			if (columns.getColumnIndex(ShaderColumns.NAME) >= 0) {
				projection += "," + ShaderColumns.NAME;
			}
			if (columns.getColumnIndex(ShaderColumns.QUALITY) >= 0) {
				projection += "," + ShaderColumns.QUALITY;
			}
		}
		try (Cursor cursor = src.rawQuery("SELECT " + projection +
				" FROM " + ShaderColumns.TABLE_NAME +
				" ORDER BY " + ShaderColumns._ID, null)) {
			int idIndex = cursor.getColumnIndexOrThrow(ShaderColumns._ID);
			int thumbIndex = cursor.getColumnIndex(ShaderColumns.THUMB);
			int nameIndex = cursor.getColumnIndex(ShaderColumns.NAME);
			int qualityIndex = cursor.getColumnIndex(ShaderColumns.QUALITY);
			boolean success = true;
			if (cursor.moveToFirst()) {
				do {
					String source = readSource(src, cursor.getLong(idIndex));
					String name = nameIndex >= 0 ? cursor.getString(nameIndex) : null;
					float quality = qualityIndex >= 0 && !cursor.isNull(qualityIndex)
							? cursor.getFloat(qualityIndex) : 1f;
					String createdDate = CursorHelpers.getString(cursor,
							ShaderColumns.CREATED);
					String modifiedDate = CursorHelpers.getString(cursor,
							ShaderColumns.MODIFIED);
					if (createdDate == null || modifiedDate == null ||
							shaderExists(dst, createdDate, modifiedDate,
								source, name, quality)) {
						continue;
					}
					long shaderId = insertShader(dst,
							source,
							name,
							createdDate,
							modifiedDate,
							cursor.getBlob(thumbIndex),
							quality);
					if (shaderId < 1) {
						success = false;
						break;
					}
				} while (cursor.moveToNext());
			}
			return success;
		}
	}

	private static boolean shaderExists(
			SQLiteDatabase db,
			String createdDate,
			String modifiedDate,
			String source,
			String name,
			float quality) {
		try (Cursor cursor = db.rawQuery(
				"SELECT " + ShaderColumns._ID +
						" FROM " + ShaderColumns.TABLE_NAME +
						" WHERE " + ShaderColumns.CREATED + " = ?" +
						" AND " + ShaderColumns.MODIFIED + " = ?" +
						" AND " + ShaderColumns.FRAGMENT_SHADER + " = ?" +
						" AND IFNULL(" + ShaderColumns.NAME + ", '') = ?" +
						" AND " + ShaderColumns.QUALITY + " = ?",
				new String[]{createdDate, modifiedDate, source,
						name != null ? name : "", Float.toString(quality)})) {
			return cursor != null && cursor.moveToFirst() && cursor.getCount() > 0;
		}
	}
}
