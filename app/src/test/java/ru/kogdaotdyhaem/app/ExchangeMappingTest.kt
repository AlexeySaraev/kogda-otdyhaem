package ru.kogdaotdyhaem.app

import org.junit.Assert.*
import org.junit.Test
import ru.kogdaotdyhaem.app.data.*
import ru.kogdaotdyhaem.app.exchange.*
import java.time.LocalDate
import java.time.YearMonth

class ExchangeMappingTest {
    private val date=LocalDate.of(2026,12,15)
    private val month=YearMonth.from(date)
    private val resident=Person(id="person-private-id",name="Закрытое имя")
    private val split=SharedShiftType("Два интервала","Д",0xff669933.toInt(),kind=SharedShiftKind.WORK,spans=listOf(
        SharedShiftSpan(1200,480,1,25,60,1),
        SharedShiftSpan(630,900,0,20,700,0)
    ))
    private fun fixture(kind:SharedShiftType=split)=SharedSchedule("Смены","Europe/Moscow",
        SharedScheduleMode.CYCLE,date,0,listOf(0),listOf(kind))
    private fun local()=fixture().toJob(resident.id)

    @Test fun splitShiftAndExactBreaksSurviveImportAndFileExport(){
        val (job, markers)=local()
        val p=Payload(people=listOf(resident),jobs=listOf(job),markers=markers)
        val roundtrip=ScheduleExchange.decode(ScheduleExchange.encode(job.toShared(p,month,true)))
        assertEquals(split.spans,roundtrip.shiftTypes.first().spans)
        assertSame(p,validateBackup(p))
    }

    @Test fun privateLocalDetailsDoNotLeaveDeviceWithSharedSchedule(){
        val (job, _)=local()
        val p=Payload(people=listOf(resident),jobs=listOf(job),markers=listOf(Marker(job.id,date.toString(),note="закрытая заметка")),
            pay=listOf(PayConfig(job.id,minor=43210)))
        val bytes=ScheduleExchange.encode(job.toShared(p,month,true))
        val text=String(bytes,Charsets.UTF_8)
        assertFalse(text.contains(resident.name)); assertFalse(text.contains(resident.id))
        assertFalse(text.contains("закрытая заметка")); assertFalse(text.contains("43210"))
        assertTrue(ScheduleExchange.decode(bytes).overrides.isEmpty())
    }

    @Test fun restoreRejectsDuplicateAndInvalidSplitIntervalsBeforeAnyWrite(){
        val (job,_)=local()
        val m=Marker(job.id,date.toString())
        val duplicate=Payload(people=listOf(resident),jobs=listOf(job),markers=listOf(m,m.copy(note="duplicate")))
        assertThrows(IllegalArgumentException::class.java){validateBackup(duplicate)}
        val pattern=job.patterns.single()
        val invalid=pattern.kinds.single().copy(segments=listOf(TimeSpan("10:30","08:10")))
        assertThrows(IllegalArgumentException::class.java){
            validateBackup(duplicate.copy(markers=emptyList(), jobs=listOf(job.copy(patterns=listOf(pattern.copy(kinds=listOf(invalid)))))))
        }
    }

    @Test fun acceptsSupportedLongCyclesFromTheSameApplication(){
        val (job,_)=local(); val old=job.patterns.single()
        val p=Payload(people=listOf(resident), jobs=listOf(job.copy(patterns=listOf(old.copy(cycle=List(730){old.cycle.first()})))))
        assertSame(p,validateBackup(p))
    }
}
