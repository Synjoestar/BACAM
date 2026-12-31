package id.surya.smartteleprompter.data;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.room.*;
import java.util.List;

@Database(entities = ScriptDatabase.Row.class, version = 2, exportSchema = true)
public abstract class ScriptDatabase extends RoomDatabase {
    public abstract Scripts scripts();

    @Entity(tableName = "scripts")
    public static class Row {
        @PrimaryKey @NonNull public String id = "";
        @NonNull public String title = "";
        @NonNull public String body = "";
        @NonNull @ColumnInfo(defaultValue = "''") public String tags = "";
        public long revision;
        public long created;
        public long updated;
        public boolean selected;
    }

    public static class TaggedRow {
        @NonNull public String id = "";
        @NonNull public String tags = "";
        public long revision;
    }

    @Dao
    public interface Scripts {
        @Query("SELECT * FROM scripts ORDER BY updated DESC, id")
        List<Row> list();

        @Query("SELECT id, revision FROM scripts ORDER BY updated DESC, id LIMIT :limit")
        List<ScriptRevision> backupRevisions(int limit);

        @Query("SELECT id, tags, revision FROM scripts WHERE tags <> ''")
        List<TaggedRow> tagged();

        @Query("UPDATE scripts SET tags=:tags, updated=:updated, revision=revision+1 " +
               "WHERE id=:id AND revision=:expected")
        int editTags(String id, long expected, String tags, long updated);

        @Query("SELECT id, title, substr(trim(body, :spaces), 1, 250) AS body, tags, revision, created, updated, selected " +
               "FROM scripts ORDER BY updated DESC, id")
        List<Row> previews(String spaces);

        // Only discard ASCII misses. Kotlin handles Unicode case pairs on either side.
        @Query("SELECT id, body FROM scripts WHERE :asciiKey IS NULL " +
               "OR length(CAST(body AS BLOB)) != length(body) OR instr(lower(body), lower(:asciiKey)) > 0")
        android.database.Cursor bodies(@Nullable String asciiKey);

        @Nullable
        @Query("SELECT * FROM scripts WHERE id=:id")
        Row byId(String id);

        @Nullable
        @Query("SELECT * FROM scripts WHERE selected=1 ORDER BY updated DESC, id LIMIT 1")
        Row selected();

        @Query("SELECT EXISTS(SELECT 1 FROM scripts)")
        boolean hasScripts();

        @Insert(onConflict = OnConflictStrategy.IGNORE)
        long insert(Row row);

        @Insert(onConflict = OnConflictStrategy.ABORT)
        void restore(List<Row> rows);

        @Query("UPDATE scripts SET title=:title, body=:body, tags=:tags, updated=:updated, revision=revision+1 " +
               "WHERE id=:id AND revision=:expected")
        int edit(String id, long expected, String title, String body, String tags, long updated);

        @Query("DELETE FROM scripts WHERE id=:id AND revision=:revision")
        int delete(String id, long revision);

        @Query("UPDATE scripts SET selected=(id=:id) WHERE (selected=1 OR id=:id) " +
               "AND EXISTS(SELECT 1 FROM scripts WHERE id=:id AND revision=:revision)")
        int select(String id, long revision);
    }
}
