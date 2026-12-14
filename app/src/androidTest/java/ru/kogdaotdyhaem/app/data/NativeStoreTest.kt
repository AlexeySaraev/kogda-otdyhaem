package ru.kogdaotdyhaem.app.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test
import ru.kogdaotdyhaem.app.validateBackup
import java.util.UUID

/** Uses only an isolated throwaway DB, never the application's user data. */
class NativeStoreTest {
    private inline fun <R> LocalDatabase.useDb(block: (LocalDatabase) -> R):R =
        try { block(this) } finally { close() }
    @Test fun recordsPersistAfterClosingAndReopeningRoom() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        val name="stability-${UUID.randomUUID()}.db"
        val person=Person("fixture","Проверка")
        val note=Event("e","2026-12-15","Заметка")
        try {
            Room.databaseBuilder(ctx, LocalDatabase::class.java, name).build().useDb { db->
                db.records().replace(listOf(
                    LocalDatabase.Record("person",person.id,StoreJson.encodeToString(Person.serializer(),person)),
                    LocalDatabase.Record("event",note.id,StoreJson.encodeToString(Event.serializer(),note))
                ))
            }
            Room.databaseBuilder(ctx, LocalDatabase::class.java, name).build().useDb { db->
                val records=db.records().all()
                assertEquals(2,records.size)
                assertEquals(person,StoreJson.decodeFromString(Person.serializer(),records.single{it.kind=="person"}.body))
                assertEquals(note,StoreJson.decodeFromString(Event.serializer(),records.single{it.kind=="event"}.body))
            }
        }finally{ctx.deleteDatabase(name)}
    }

    @Test fun duplicateBackupIsRejectedWithoutReplacingStoredRecords() {
        val ctx=InstrumentationRegistry.getInstrumentation().targetContext
        Room.inMemoryDatabaseBuilder(ctx, LocalDatabase::class.java).build().useDb { db->
            db.records().put(listOf(LocalDatabase.Record("person","old","payload-before")))
            val e=Event("same","2026-12-15","Один")
            val incompatible=Payload(events=listOf(e,e.copy(title="Два")))
            assertThrows(IllegalArgumentException::class.java){validateBackup(incompatible)}
            assertEquals("payload-before",db.records().all().single().body)
        }
    }
}
