package ru.kogdaotdyhaem.app

import ru.kogdaotdyhaem.app.data.*
import ru.kogdaotdyhaem.app.exchange.*
import ru.kogdaotdyhaem.app.ui.schedule.*
import java.time.*

private fun Kind.toShared()=SharedShiftType(name,short,(color?:0xff27695fL).toInt(),icon.orEmpty(),when(t){
 ShiftTone.DAY->SharedShiftKind.WORK;ShiftTone.NIGHT->SharedShiftKind.NIGHT;ShiftTone.OFF->SharedShiftKind.OFF;ShiftTone.RECOVERY->SharedShiftKind.RECOVERY
 ShiftTone.VACATION->SharedShiftKind.VACATION;ShiftTone.SICK->SharedShiftKind.SICK;ShiftTone.SIDE_JOB->SharedShiftKind.SIDE_JOB;ShiftTone.TRIP->SharedShiftKind.TRIP
 ShiftTone.UNDEFINED->SharedShiftKind.UNDEFINED;ShiftTone.CUSTOM->SharedShiftKind.CUSTOM
},buildList {
    if (start != null && end != null && work) {
        add(TimeSpan(start, end, extra, pause, pauseStart, pauseStartOffset ?: inferredBreakOffset(start,pauseStart,extra)).toSharedSpan())
    }
    if (work) addAll(segments.map { it.toSharedSpan() })
})
private fun inferredBreakOffset(start:String, rest:String?, endOffset:Int): Int =
    if (endOffset > 0 && rest != null && LocalTime.parse(rest) < LocalTime.parse(start)) 1 else 0

private fun TimeSpan.toSharedSpan(): SharedShiftSpan =
    SharedShiftSpan(LocalTime.parse(start).toSecondOfDay()/60, LocalTime.parse(end).toSecondOfDay()/60,
        extra, pause, pauseStart?.let(LocalTime::parse)?.toSecondOfDay()?.div(60), pauseStartOffset)
internal fun Job.toShared(data:Payload,month:YearMonth,include:Boolean):SharedSchedule{
 val p=on(month.atDay(1));val kinds=(p.kinds+special.values).distinctBy{it.id}
 val idx=kinds.mapIndexed{i,k->k.id to i}.toMap()
 val mode=when(p.template){"WEEKDAYS"->SharedScheduleMode.WEEKLY;"MANUAL"->SharedScheduleMode.MANUAL;else->SharedScheduleMode.CYCLE}
 val seq=when(mode){SharedScheduleMode.WEEKLY->DayOfWeek.values().map{idx[p.week[it.name]]?:idx.getValue(EditorShiftIds.OFF)};else->p.cycle.map{idx[it]?:idx.getValue(EditorShiftIds.OFF)}}
 val edits=if(include)data.markers.filter{it.job==id&&YearMonth.from(LocalDate.parse(it.date))==month}.mapNotNull{m->idx[m.selected]?.let{SharedOverride(LocalDate.parse(m.date),it)}}else emptyList()
 return SharedSchedule(title,p.zone,mode,LocalDate.parse(p.anchor),if(mode==SharedScheduleMode.CYCLE)p.offset else 0,seq,kinds.map{it.toShared()},edits,p.federal)
}
internal fun SharedSchedule.toJob(owner:String,existing:String?=null):Pair<Job,List<Marker>>{
 val types=shiftTypes.mapIndexed{i,k->
  val s=k.spans.firstOrNull();val tone=when(k.kind){
   SharedShiftKind.WORK->ShiftTone.DAY;SharedShiftKind.NIGHT->ShiftTone.NIGHT;SharedShiftKind.OFF->ShiftTone.OFF
   SharedShiftKind.RECOVERY->ShiftTone.RECOVERY;SharedShiftKind.VACATION->ShiftTone.VACATION;SharedShiftKind.SICK->ShiftTone.SICK
   SharedShiftKind.SIDE_JOB->ShiftTone.SIDE_JOB;SharedShiftKind.TRIP->ShiftTone.TRIP;SharedShiftKind.UNDEFINED->ShiftTone.UNDEFINED;SharedShiftKind.CUSTOM->ShiftTone.CUSTOM}
  fun time(m:Int)=LocalTime.of(m/60,m%60).toString()
  Kind("imp-$i",k.name,k.symbol,tone.name,s?.startMinute?.let(::time),s?.endMinute?.let(::time),s?.endDayOffset?:0,s?.unpaidBreakMinutes?:0,s?.breakStartMinute?.let(::time),color=k.colorArgb.toLong() and 0xffffffffL,icon=k.icon.ifBlank{null},segments=k.spans.drop(1).map {
    TimeSpan(time(it.startMinute),time(it.endMinute),it.endDayOffset,it.unpaidBreakMinutes,it.breakStartMinute?.let(::time),it.breakStartDayOffset)
  },pauseStartOffset=s?.breakStartMinute?.let{s.breakStartDayOffset})
 }
 val ids=sequence.map{types[it].id}
 val pattern=Pattern(template=when(mode){SharedScheduleMode.CYCLE->"CUSTOM";SharedScheduleMode.WEEKLY->"WEEKDAYS";SharedScheduleMode.MANUAL->"MANUAL"},anchor=anchorDate.toString(),offset=anchorIndex,zone=zoneId,cycle=if(mode==SharedScheduleMode.CYCLE)ids else emptyList(),kinds=types,
   week=if(mode==SharedScheduleMode.WEEKLY)DayOfWeek.values().mapIndexed{i,x->x.name to ids[i]}.toMap()else emptyMap(),federal=federalCalendar)
 val job=Job(existing?:uid(),owner,name,listOf(pattern))
 val edits=overrides.map{Marker(job.id,it.date.toString(),it.shiftTypeIndex?.let{n->types[n].id}?:EditorShiftIds.OFF)}
 return job to edits
}
internal fun validateBackup(p:Payload):Payload{
 require(p.people.size<=150&&p.jobs.size<=200&&p.markers.size<=30_000&&p.events.size<=10_000&&p.changes.size<=10_000){"Слишком большая копия."}
 val ids=p.people.map{it.id}.toSet();val jobs=p.jobs.map{it.id}.toSet()
 require(ids.size==p.people.size&&jobs.size==p.jobs.size&&p.people.all{it.name.isNotBlank()&&it.name.length<=100}&&p.jobs.all{it.owner in ids&&it.patterns.isNotEmpty()&&it.title.isNotBlank()}){"В копии нарушены связи графиков."}
 fun date(s:String){require(LocalDate.parse(s).year in 1900..2200){"Дата вне поддерживаемого диапазона."}}
 fun span(e:TimeSpan){
    val start=LocalTime.parse(e.start)
    val end=LocalTime.parse(e.end)
    val n=e.extra.toLong()*1440 + (end.toSecondOfDay()-start.toSecondOfDay())/60
    require(e.extra in 0..366 && n>0 && e.pause>=0 && e.pause<=n){"В копии есть некорректный рабочий интервал."}
    val rest=e.pauseStart?.let(LocalTime::parse)
    if(rest==null) require(e.pauseStartOffset==0) else {
        val offset=e.pauseStartOffset.toLong()*1440 + (rest.toSecondOfDay()-start.toSecondOfDay())/60
        require(e.pauseStartOffset in 0..e.extra && offset>=0 && offset+e.pause<=n){"В копии есть некорректный перерыв."}
    }
 }
 fun <T> unique(values:List<T>){require(values.size==values.toSet().size){"В копии есть повторяющиеся записи."}}
 unique(p.markers.map{it.key});unique(p.events.map{it.id});unique(p.changes.map{it.id});unique(p.pay.map{it.job})
 p.jobs.forEach{j->j.patterns.forEach{v->
  date(v.anchor);v.from?.let(::date);ZoneId.of(v.zone);require(v.template in ScheduleTemplate.values().map{it.name})
  require(v.cycle.size<=3660&&v.kinds.size<=128&&v.kinds.map{it.id}.distinct().size==v.kinds.size)
  val k=v.kinds.map{it.id}.toSet()+special.keys
  require(v.cycle.all{k.contains(it)}&&v.week.values.all{k.contains(it)})
  v.kinds.forEach{x->
    ShiftTone.valueOf(x.tone)
    val start=x.start;val end=x.end
    require((start==null)==(end==null) && x.segments.size<=11)
    if(start!=null && end!=null) span(TimeSpan(start,end,x.extra,x.pause,x.pauseStart,x.pauseStartOffset ?: inferredBreakOffset(start,x.pauseStart,x.extra)))
    x.segments.forEach(::span)
    x.pauseStart?.let(LocalTime::parse)
  }
 }}
 p.markers.forEach{m->require(m.job in jobs);date(m.date);m.actual?.let(::span);(m.extras+m.side).forEach(::span)}
 p.events.forEach{date(it.date)}
 p.changes.forEach{require(it.job in jobs&&it.minor>=0);date(it.date)}
 p.pay.forEach{pay->
    require(pay.job in jobs && pay.minor>=0 && pay.nightMinor>=0 && pay.sideMinor>=0 && pay.deductionsPercent in 0..100)
    unique(pay.rateHistory.map{it.from})
    pay.rateHistory.forEach{r->
        date(r.from)
        require(r.mode in setOf("hour","shift","month","separate") && r.minor>=0 && r.nightMinor>=0 && (r.sideMinor?:0)>=0)
    }
 }
 require(p.prefs.commute in 0..240&&p.prefs.reminderMinutes in 0..1440);p.prefs.recoveryAfter?.let(LocalTime::parse)
 return p
}
