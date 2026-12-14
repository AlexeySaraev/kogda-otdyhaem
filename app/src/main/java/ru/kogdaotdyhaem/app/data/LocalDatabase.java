package ru.kogdaotdyhaem.app.data;

import androidx.annotation.NonNull;
import androidx.room.Dao;
import androidx.room.Database;
import androidx.room.Entity;
import androidx.room.Insert;
import androidx.room.OnConflictStrategy;
import androidx.room.Query;
import androidx.room.RoomDatabase;
import androidx.room.Transaction;
import java.util.List;

@Database(entities = {LocalDatabase.Record.class}, version = 1, exportSchema = true)
public abstract class LocalDatabase extends RoomDatabase {
    @Entity(tableName = "local_records", primaryKeys = {"kind", "id"})
    public static class Record {
        @NonNull public String kind;
        @NonNull public String id;
        @NonNull public String body;
        public Record(@NonNull String kind, @NonNull String id, @NonNull String body) {
            this.kind = kind; this.id = id; this.body = body;
        }
    }
    @Dao
    public abstract static class Records {
        @Query("SELECT * FROM local_records ORDER BY kind, id") public abstract List<Record> all();
        @Insert(onConflict = OnConflictStrategy.REPLACE) public abstract void put(List<Record> items);
        @Query("DELETE FROM local_records") public abstract void deleteAll();
        @Transaction public void replace(List<Record> items) { deleteAll(); put(items); }
    }
    public abstract Records records();
}
