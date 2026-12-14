package ru.kogdaotdyhaem.app.data

import kotlinx.serialization.Serializable
import ru.kogdaotdyhaem.app.ui.schedule.*
import ru.kogdaotdyhaem.app.domain.DayType
import ru.kogdaotdyhaem.app.domain.Schedule
import ru.kogdaotdyhaem.app.domain.ScheduleVersion
import ru.kogdaotdyhaem.app.domain.ShiftType
import ru.kogdaotdyhaem.app.domain.ShiftWindow
import java.time.*
import java.time.temporal.ChronoUnit
import java.util.UUID

fun uid(): String = UUID.randomUUID().toString()
@Serializable data class Person(val id:String=uid(),val name:String)
@Serializable data class Kind(val id:String,val name:String,val short:String,val tone:String,val start:String?=null,val end:String?=null,val extra:Int=0,val pause:Int=0,val pauseStart:String?=null,val rub:String?=null,val color:Long?=null,val icon:String?=null,val segments:List<TimeSpan> = emptyList(),val pauseStartOffset:Int?=null){
 val t get()=ShiftTone.valueOf(tone)
 fun toEditor()=ShiftEditorItem(id,name,short,t,start?.let(LocalTime::parse),end?.let(LocalTime::parse),extra,pause,pauseStart?.let(LocalTime::parse),rub?.toBigDecimalOrNull(),color,icon,
  segments=segments.map{it.toEditorTime()},breakStartOffsetDays=pauseStartOffset)
 val work get()=t.isWork
}
@Serializable data class Pattern(val from:String?=null,val template:String,val anchor:String,val offset:Int=0,val zone:String,val cycle:List<String>,val kinds:List<Kind>,val week:Map<String,String> = emptyMap(),val federal:Boolean=false)
@Serializable data class Job(val id:String=uid(),val owner:String,val title:String,val patterns:List<Pattern>)
@Serializable data class TimeSpan(val start:String,val end:String,val extra:Int=0,val pause:Int=0,val pauseStart:String?=null,val pauseStartOffset:Int=0)
fun ScheduleDayTimeInput.toStoredTimeSpan():TimeSpan=TimeSpan(start.toString(),end.toString(),endOffsetDays,
 breakMinutes,breakStart?.toString(),breakStartOffsetDays)
private fun TimeSpan.toEditorTime():ScheduleDayTimeInput=ScheduleDayTimeInput(LocalTime.parse(start),LocalTime.parse(end),
 extra,pause,breakStart=pauseStart?.let(LocalTime::parse),breakStartOffsetDays=pauseStartOffset)
@Serializable data class Marker(val job:String,val date:String,val selected:String?=null,val note:String?=null,val completed:Boolean=false,val actual:TimeSpan?=null,val extras:List<TimeSpan> = emptyList(),val side:List<TimeSpan> = emptyList()) { val key get()="$job/$date" }
@Serializable data class Event(val id:String=uid(),val date:String,val title:String,val reminder:Boolean=false)
@Serializable data class PayRateEdit(val from:String,val mode:String,val minor:Long,val nightMinor:Long=0,val sideMinor:Long?=null)
@Serializable data class PayConfig(val job:String,val mode:String="hour",val minor:Long=0,val nightPercent:Int=0,val deductionsPercent:Int=0,val nightMinor:Long=0,val sideMinor:Long=0,val nightStart:String="22:00",val nightEnd:String="06:00",val holidayFactor:String="1",val overtimeAfter:Int=0,val overtimeFactor:String="1",val allowancePercent:Int=0,val payDays:List<Int> = emptyList(),val rateHistory:List<PayRateEdit> = emptyList(),val sideRateSpecified:Boolean=false)
@Serializable data class PayChange(val id:String=uid(),val job:String,val date:String,val kind:String,val minor:Long,val note:String="")
@Serializable data class Prefs(val onboarded:Boolean=false,val theme:String="system",val monday:Boolean=true,val vacationFree:Boolean=false,val sickFree:Boolean=false,val recoveryAfter:String?=null,val commute:Int=0,val notify:Boolean=false,val reminderMinutes:Int=60)
@Serializable data class Payload(val people:List<Person> = emptyList(),val jobs:List<Job> = emptyList(),val markers:List<Marker> = emptyList(),val events:List<Event> = emptyList(),val pay:List<PayConfig> = emptyList(),val changes:List<PayChange> = emptyList(),val prefs:Prefs=Prefs()) {
 fun marker(job:String,day:LocalDate)=markers.firstOrNull{it.job==job&&it.date==day.toString()}
 fun edit(m:Marker)=copy(markers=markers.filterNot{it.key==m.key}+m)
}
fun ScheduleEditorInput.toPattern(day:LocalDate?=null,federal:Boolean=false)=Pattern(day?.toString(),template.name,anchorDate.toString(),anchorIndex,zoneId.id,cycle,
 shifts.map{Kind(it.id,it.name,it.abbreviation,it.tone.name,it.start?.toString(),it.end?.toString(),it.endOffsetDays,it.breakMinutes,it.breakStart?.toString(),it.rateRubles?.toPlainString(),it.colorArgb,it.icon,
   segments=it.segments.map{span->span.toStoredTimeSpan()},pauseStartOffset=it.breakStartOffsetDays)},workWeek.mapKeys{it.key.name},federal)
fun Job.on(day:LocalDate)=patterns.filter{it.from==null||LocalDate.parse(it.from)<=day}.maxByOrNull{it.from?:""}?:patterns.first()
fun Job.toEditor(day:LocalDate=LocalDate.now()):ScheduleEditorInput=on(day).let{p->ScheduleEditorInput(title,owner,ScheduleTemplate.valueOf(p.template),LocalDate.parse(p.anchor),p.offset,ZoneId.of(p.zone),p.cycle,p.kinds.map{it.toEditor()},p.week.mapKeys{DayOfWeek.valueOf(it.key)})}
fun Pattern.idFor(date:LocalDate):String?=when{
 template=="MANUAL" -> null
 template=="WEEKDAYS" -> if(federal&&date in Federal.daysOff(date.year)) EditorShiftIds.OFF else if(federal&&date in Federal.workingWeekends(date.year)) week[Federal.workingDayMovedFrom(date)?.dayOfWeek?.name]?:EditorShiftIds.DAY else week[date.dayOfWeek.name]
 cycle.isEmpty()->null
 else -> cycle[Math.floorMod(ChronoUnit.DAYS.between(LocalDate.parse(anchor),date)+offset,cycle.size.toLong()).toInt()]
}
fun Job.kind(data:Payload,d:LocalDate):Kind?{
 val p=on(d);val choice=data.marker(id,d)?.selected?:p.idFor(d)
 return p.kinds.firstOrNull{it.id==choice}?:choice?.let{special[it]}
}
val special=listOf(Kind(EditorShiftIds.OFF,"Выходной","В","OFF"),Kind(EditorShiftIds.VACATION,"Отпуск","ОТ","VACATION"),Kind(EditorShiftIds.SICK,"Больничный","Б","SICK")).associateBy{it.id}
data class Occurrence(
 val start:ZonedDateTime,val end:ZonedDateTime,val pause:Int,val kind:Kind?,
 val actual:Boolean=false,val extra:Boolean=false,val slot:String="primary",val breakStart:ZonedDateTime?=null
){
 val minutes get()=(Duration.between(start,end).toMinutes()-pause).coerceAtLeast(0)
}

private fun Kind.plannedSpans():List<TimeSpan>{
 val first=if(start!=null&&end!=null)TimeSpan(start,end,extra,pause,pauseStart,
  pauseStartOffset?:if(extra>0&&pauseStart!=null&&runCatching{LocalTime.parse(pauseStart)<LocalTime.parse(start)}.getOrDefault(false))1 else 0
 )else null
 return listOfNotNull(first)+segments
}

/** One subtraction per shortened workday, starting at its last scheduled interval. */
private fun Kind.plannedSpans(pattern:Pattern,date:LocalDate):List<TimeSpan>{
 val spans=plannedSpans()
 if(!pattern.federal||pattern.template!="WEEKDAYS"||date !in Federal.short(date.year))return spans
 val result=spans.toMutableList()
 val ranked=spans.indices.sortedByDescending{i->runCatching{date.plusDays(spans[i].extra.toLong()).atTime(LocalTime.parse(spans[i].end))}.getOrNull()}
 var remaining=Duration.ofHours(1)
 for(i in ranked){
  if(remaining.isZero)break
  val x=spans[i]
  val s=runCatching{date.atTime(LocalTime.parse(x.start))}.getOrNull()?:continue
  val e=runCatching{date.plusDays(x.extra.toLong()).atTime(LocalTime.parse(x.end))}.getOrNull()?:continue
  if(e<=s)continue
  val reduction=remaining.coerceAtMost(Duration.between(s,e))
  val adjusted=e.minus(reduction)
  remaining=remaining.minus(reduction)
  result[i]=x.copy(end=adjusted.toLocalTime().toString(),extra=ChronoUnit.DAYS.between(date,adjusted.toLocalDate()).toInt())
 }
 return result.filter { x->runCatching{x.extra>0||LocalTime.parse(x.start)<LocalTime.parse(x.end)}.getOrDefault(false) }
}

private fun TimeSpan.asWindow(includeBreak:Boolean):ShiftWindow?=runCatching{
 val s=LocalTime.parse(start);val e=LocalTime.parse(end)
 val noBreak=ShiftWindow(s,e,extra)
 if(!includeBreak)return@runCatching noBreak
 val date=LocalDate.of(2026,1,1)
 val nominal=Duration.between(date.atTime(s),date.plusDays(extra.toLong()).atTime(e))
 val unpaid=Duration.ofMinutes(pause.coerceAtLeast(0).toLong()).coerceAtMost(nominal)
 val timed=pauseStart?.let{runCatching{LocalTime.parse(it)}.getOrNull()}
 if(timed==null)noBreak.copy(unpaidBreak=unpaid)
 else runCatching{noBreak.copy(unpaidBreak=unpaid,breakStart=timed,breakStartDayOffset=pauseStartOffset)}
     .getOrElse{noBreak.copy(unpaidBreak=unpaid)}
}.getOrNull()

fun Job.occurrences(data:Payload,date:LocalDate,actual:Boolean=false):List<Occurrence>{
 val p=on(date);val zone=ZoneId.of(p.zone);val k=kind(data,date);val m=data.marker(id,date)
 val out=mutableListOf<Occurrence>()
 fun put(span:TimeSpan,kind:Kind?,slot:String="primary"){
  val interval=span.asWindow(includeBreak=true)?.toInterval(date,zone)?:return
  out+=Occurrence(interval.start.atZone(zone),interval.end.atZone(zone),interval.unpaidBreak.toMinutes().toInt(),kind,
      actual,slot!="primary",slot,interval.breakStart?.atZone(zone))
 }
 // A separate confirmed actual interval is a record, not a property of the current planned day.
 if(actual&&m?.actual!=null)put(m.actual,k?.takeIf{it.work})
 else if(k?.work==true&&(!actual||m?.completed==true)) k.plannedSpans(p,date).forEach{put(it,k)}
 if(!actual||m?.completed==true){
  m?.extras.orEmpty().forEachIndexed{i,span->put(span,k?.takeIf{it.work},"extra:"+i)}
  m?.side.orEmpty().forEachIndexed{i,span->put(span,Kind("side","Подработка","П","SIDE_JOB"),"side:"+i)}
 }
 return out
}

private fun ShiftTone.dayType()=when(this){
 ShiftTone.DAY,ShiftTone.CUSTOM->DayType.DAY_SHIFT;ShiftTone.NIGHT->DayType.NIGHT_SHIFT
 ShiftTone.OFF->DayType.OFF;ShiftTone.RECOVERY->DayType.RECOVERY;ShiftTone.VACATION->DayType.VACATION
 ShiftTone.SICK->DayType.SICK_LEAVE;ShiftTone.SIDE_JOB->DayType.EXTRA_WORK
 ShiftTone.TRIP->DayType.BUSINESS_TRIP;ShiftTone.UNDEFINED->DayType.UNKNOWN
}
private val unknownAvailability=ShiftType("undefined","Неопределённый день","?",DayType.UNKNOWN)

private fun Kind.availabilityShift():ShiftType{
 val spans=if(work)plannedSpans()else emptyList()
 val windows=spans.mapNotNull{it.asWindow(includeBreak=false)}
 val type=if(work&&(windows.isEmpty()||windows.size!=spans.size))DayType.UNKNOWN else t.dayType()
 return ShiftType(id.ifBlank{"undefined"},name.ifBlank{"Неопределённый день"},short.ifBlank{"?"},type,
  color?.and(0xffffffffL),windows)
}
private fun Pattern.availabilityVersion():ScheduleVersion{
 val choices=(special.values+kinds).associateBy{it.id}
 val weeklyMode=template=="WEEKDAYS"
 val manualMode=template=="MANUAL"||!weeklyMode&&cycle.isEmpty()
 val direct=if(weeklyMode||manualMode)emptyList()else cycle.map{choices[it]?.availabilityShift()?:unknownAvailability}
 val weekly=if(!weeklyMode)emptyMap()else DayOfWeek.values().associateWith{choices[week[it.name]]?.availabilityShift()?:unknownAvailability}
 return ScheduleVersion(direct.map{it.kind},LocalDate.parse(anchor),if(direct.isEmpty())0 else offset.coerceIn(0,direct.lastIndex),
  ZoneId.of(zone),weekly.mapValues{it.value.kind},manualMode,
  customCycle=direct.withIndex().associate{it.index to it.value},customWeekly=weekly)
}

/** The planner consumes the same stored shifts as the calendar, including imported split spans. */
fun Job.toAvailabilitySchedule(data:Payload,from:LocalDate,to:LocalDate):Schedule{
 require(from<=to)
 val base=patterns.firstOrNull{it.from==null}?:patterns.minBy{it.from.orEmpty()}
 val v=base.availabilityVersion()
 val versions=patterns.mapNotNull{p->p.from?.let{LocalDate.parse(it) to p.availabilityVersion()}}.toMap()
 val markers=data.markers.filter{it.job==id}.mapNotNull{m->runCatching{LocalDate.parse(m.date) to m}.getOrNull()}.toMap()
 val longest=(patterns.flatMap{p->p.kinds.flatMap{it.plannedSpans()}}+markers.values.flatMap{it.extras+it.side})
     .maxOfOrNull{it.extra.coerceIn(0,366)}?:0
 val custom=mutableMapOf<LocalDate,ShiftType>()
 val intervals=mutableMapOf<LocalDate,List<ShiftWindow>>()
 val commuteDays=(data.prefs.commute.coerceAtLeast(0).toLong()+1439L)/1440L
 var date=from.minusDays(longest.toLong()+3+commuteDays)
 val through=to.plusDays(3+commuteDays)
 while(date<=through){
  val p=on(date);val marker=markers[date]
  val federal=p.federal&&p.template=="WEEKDAYS"&&Federal.label(date)!=null
  val choice=marker?.selected?:p.idFor(date)
  val k=p.kinds.firstOrNull{it.id==choice}?:special[choice]
  val added=marker?.extras.orEmpty()+marker?.side.orEmpty()
  if(marker?.selected!=null||federal)custom[date]=k?.availabilityShift()?:unknownAvailability
  if(added.isNotEmpty()||federal&&k?.work==true&&date in Federal.short(date.year)){
   val plan=if(k?.work==true)k.plannedSpans(p,date)else emptyList()
   val combined=plan+added
   val windows=combined.mapNotNull{it.asWindow(includeBreak=false)}
   intervals[date]=windows
   if(windows.size!=combined.size)custom[date]=unknownAvailability
  }
  date=date.plusDays(1)
 }
 return Schedule(v.anchorDate,v.cycle,anchorIndex=v.anchorIndex,zoneId=v.zoneId,weekly=v.weekly,manual=v.manual,
   windows=v.windows,workIntervalsByDate=intervals,versions=versions,customCycle=v.customCycle,
   customWeekly=v.customWeekly,customOverrides=custom)
}
object Federal{
 private val recurring=(1..8).map{"01-%02d".format(java.util.Locale.ROOT,it)}+listOf("02-23","03-08","05-01","05-09","06-12","11-04")
 private fun year(y:Int,days:List<String>)=days.map{LocalDate.parse("$y-$it")}.toSet()
 fun supported(y:Int)=y in 2026..2027
 fun holidays(y:Int)=year(y,recurring)
 fun daysOff(y:Int)=holidays(y)+year(y,when(y){2026->listOf("01-09","03-09","05-11","12-31");2027->listOf("02-22","05-03","05-10","06-14","11-05","12-31");else->emptyList()})
 fun workingWeekends(y:Int)=year(y,if(y==2027)listOf("02-20")else emptyList())
 fun workingDayMovedFrom(date:LocalDate)=if(date==LocalDate.of(2027,2,20))LocalDate.of(2027,2,22)else null
 fun short(y:Int)=year(y,when(y){2026->listOf("04-30","05-08","06-11","11-03");2027->listOf("02-20","04-30","06-11","11-03");else->emptyList()})
 fun label(d:LocalDate)=when{d in holidays(d.year)->"Федеральный праздник";d in daysOff(d.year)->"Перенесённый выходной";d in workingWeekends(d.year)->"Рабочая суббота";d in short(d.year)->"Сокращённый рабочий день";else->null}
}
