package ru.kogdaotdyhaem.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import ru.kogdaotdyhaem.app.data.*
import ru.kogdaotdyhaem.app.ui.schedule.*
import java.time.*
import java.time.temporal.ChronoUnit

class MainActivity: ComponentActivity(){
 override fun onCreate(savedInstanceState:Bundle?){super.onCreate(savedInstanceState);enableEdgeToEdge();setContent{ App() }}
}

private val light=lightColorScheme(primary=Color(0xFF17634E),onPrimary=Color.White,primaryContainer=Color(0xFFD7F3E6),onPrimaryContainer=Color(0xFF082C21),secondary=Color(0xFF375F75),background=Color(0xFFF7F9F8),surface=Color(0xFFF7F9F8),surfaceVariant=Color(0xFFE7EEEA),onSurfaceVariant=Color(0xFF374F46))
private val dark=darkColorScheme(primary=Color(0xFF96DABF),primaryContainer=Color(0xFF174E3E),secondary=Color(0xFFA8CDE6),background=Color(0xFF111916),surface=Color(0xFF151E1A),surfaceVariant=Color(0xFF22352E))
@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun App(store:Store=viewModel()){
 val data by store.state.collectAsStateWithLifecycle();val loaded by store.loaded.collectAsStateWithLifecycle()
 val loadError by store.loadError.collectAsStateWithLifecycle()
 val sysDark=isSystemInDarkTheme();val isDark=when(data.prefs.theme){"dark"->true;"light"->false;else->sysDark}
 var tab by rememberSaveable{mutableStateOf(0)}
 var modal by rememberSaveable{mutableStateOf<String?>(null)}
 var editing by rememberSaveable{mutableStateOf<String?>(null)}
 var calendarDate by rememberSaveable{mutableStateOf(LocalDate.now().toString())}
 var pendingDay by rememberSaveable{mutableStateOf<String?>(null)}
 var selectedJobList by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
 val allJobIds=data.jobs.map{it.id}.toSet()
 val visibleJobs=selectedJobList.filter{it in allJobIds}.toSet()
 var draftJobId by rememberSaveable { mutableStateOf<String?>(null) }
 var pendingSave by rememberSaveable { mutableStateOf<String?>(null) }
 val editorWrite by store.editorWrite.collectAsStateWithLifecycle()
 val editorBusy=pendingSave!=null
 var editorError by remember{mutableStateOf<String?>(null)}
 val snackbar=remember { SnackbarHostState() };val sections=rememberSaveableStateHolder()
 LaunchedEffect(store){store.notice.collect{snackbar.showSnackbar(it)}}
 val today=LocalDate.now();val labels=listOf("Главная","Календарь","Вместе","Финансы","Ещё")
 val marks=listOf("⌂","▦","♧","₽","⋯")
 fun edit(id:String?){editing=id;draftJobId=id?:uid();pendingSave=null;editorError=null;modal="editor"}
 LaunchedEffect(loaded,pendingSave,editorWrite){
  val request=pendingSave?:return@LaunchedEffect
  if(!loaded)return@LaunchedEffect
  val write=editorWrite
  when{
   write?.request==request&&write.saved==true->{pendingSave=null;modal=null;tab=1}
   write?.request==request&&write.saved==false->{pendingSave=null;editorError="Не удалось сохранить график. Попробуй ещё раз."}
   write?.request!=request->{
    pendingSave=null
    if(editing==null&&draftJobId!=null&&data.jobs.any{it.id==draftJobId}){modal=null;tab=1}
    else editorError="Не удалось подтвердить сохранение. Попробуй ещё раз."
   }
  }
 }
 fun day(d:LocalDate){calendarDate=d.toString();pendingDay=d.toString();tab=1}
 fun start(){if(data.people.isEmpty())store.update{if(it.people.isEmpty())it.copy(people=listOf(Person(name="Я")))else it};edit(null)}
 BackHandler(modal!=null){if(!editorBusy)modal=null}
 MaterialTheme(colorScheme=if(isDark)dark else light){
  Scaffold(snackbarHost={SnackbarHost(snackbar)},topBar={
   if(loaded&&data.prefs.onboarded&&modal==null) TopAppBar(title={Text(if(tab==0)"Когда отдыхаем?" else labels[tab])})
  },bottomBar={
   if(loaded&&data.prefs.onboarded&&modal==null) NavigationBar{
    labels.forEachIndexed{i,l->NavigationBarItem(selected=tab==i,onClick={tab=i},icon={Text(marks[i],style=MaterialTheme.typography.titleLarge)},label={Text(l,maxLines=1)})}
   }
  }){ p->Box(Modifier.fillMaxSize().padding(p)){
   if(!loaded){
    if(loadError) EmptyContent("Календарь не открылся","Сохранённые данные не были удалены. Попробуй открыть хранилище ещё раз.","Повторить",store::retryLoad)
    else Column(Modifier.fillMaxSize().padding(24.dp),verticalArrangement=Arrangement.Center){CircularProgressIndicator();Text("Открываем календарь…",Modifier.padding(top=12.dp))}
    return@Box
   }
   when(modal){
    "editor"->{
      val job=data.jobs.firstOrNull{it.id==editing}
      ScheduleEditorScreen(profiles=data.people.map{ScheduleProfileOption(it.id,it.name)},onSave={input->
       if(!editorBusy)try{require(input.personId.isNotBlank()){ "Выбери профиль" };require(input.name.isNotBlank()){ "Введи название" };
        val pattern=input.toPattern(federal=job?.on(today)?.federal?:false)
        val jobId=draftJobId ?: (editing ?: uid()).also{draftJobId=it}
        val editingExisting=editing!=null
        val request=uid()
        pendingSave=request;editorError=null
        store.saveEditor(request){ state->
         require(state.people.any{it.id==input.personId}){"Выбранный профиль удалён. Выбери другой."}
         val found=state.jobs.firstOrNull{it.id==jobId}
         require(!editingExisting || found!=null){"График больше не существует."}
         val updated=if(!editingExisting) Job(id=jobId,owner=input.personId,title=input.name,patterns=listOf(pattern))
          else found!!.copy(owner=input.personId,title=input.name,patterns=found.patterns.filter{it.from!=today.toString()}+pattern.copy(from=today.toString()))
         state.copy(jobs=state.jobs.filter{it.id!=updated.id}+updated,prefs=state.prefs.copy(onboarded=true))
        }
       }catch(e:IllegalArgumentException){editorError=e.message}
      },onBack={if(!editorBusy)modal=null},onCreateProfile={name->store.update { it.copy(people=it.people+Person(name=name)) }},initial=job?.toEditor(today),error=editorError,busy=editorBusy)
    }
    "exchange"->ExchangeScreen(data,store){modal=null}
    else->if(!data.prefs.onboarded) OnboardingScreen(onCreate={start()},onSkip={store.update{it.copy(prefs=it.prefs.copy(onboarded=true))}})
    else sections.SaveableStateProvider(tab){when(tab){
     0->HomeScreen(data,today,onNew={start()},onDay=::day,onTogether={tab=2},onFinance={tab=3})
     1->if(data.jobs.isEmpty()) EmptyContent("Ещё нет рабочего графика","Добавь график, чтобы увидеть рабочие дни, выходные и детали смены.","Создать график",::start)
        else key(calendarDate){
         val onDays=data.jobs.filter{visibleJobs.isEmpty()||it.id in visibleJobs}
         ScheduleCalendarScreen(today=today,forDate={d->dayUi(data,data.jobs,d)},onDayAction={cmd->editDay(store,cmd)},initialDate=LocalDate.parse(calendarDate),
           monthSummary={m->val rows=(1..m.lengthOfMonth()).flatMap{n->onDays.flatMap{it.occurrences(data,m.atDay(n))}};CalendarMonthSummary(rows.size,rows.sumOf{it.minutes})},
           schedules=data.jobs.map{CalendarScheduleOption(it.id,it.title,it.owner,ZoneId.of(it.on(today).zone))},selectedScheduleIds=visibleJobs,onSchedulesSelected={selectedJobList=ArrayList(it)},
           weekStart=if(data.prefs.monday)DayOfWeek.MONDAY else DayOfWeek.SUNDAY,onCreateSchedule=::start,initialDayDetails=pendingDay?.let(LocalDate::parse))
         LaunchedEffect(pendingDay){pendingDay=null}
        }
     2->TogetherScreen(data,today,store,::day)
     3->FinanceScreen(data,today,store)
     4->MoreScreen(data,store,onNew=::start,onEdit=::edit,onShare={modal="exchange"})
    }}
   }
  }}
 }
}
fun dayUi(data:Payload,jobs:List<Job>,d:LocalDate):CalendarDayUi{
 val entries=jobs.flatMap{j->
  val zone=ZoneId.of(j.on(d).zone)
  val k=j.kind(data,d);val m=data.marker(j.id,d);val actual=m?.actual
  val rawPrimary=(actual ?: k?.let{q->if(q.start!=null&&q.end!=null)TimeSpan(q.start,q.end,q.extra,q.pause,q.pauseStart,q.pauseStartOffset ?: if(q.extra>0&&q.pauseStart!=null&&LocalTime.parse(q.pauseStart)<LocalTime.parse(q.start))1 else 0) else null})
  val actualOnly=actual!=null&&k?.work!=true
  val primary=if(k!=null||actualOnly)listOf(CalendarEntryUi(j.id+"/primary",j.id,j.title,
   if(actualOnly)"Фактическая смена" else k!!.name,if(actualOnly)"Ф" else k!!.short,if(actualOnly)ShiftTone.DAY else k!!.t,
   rawPrimary?.start?.let(LocalTime::parse),rawPrimary?.end?.let(LocalTime::parse),rawPrimary?.extra?:0,m?.completed==true,
   j.occurrences(data,d).firstOrNull()?.minutes,k?.color,k?.icon,actualOnly||k?.work==true,originDate=d,personId=j.owner,zoneId=zone,
   breakMinutes=rawPrimary?.pause?:0,breakStart=rawPrimary?.pauseStart?.let(LocalTime::parse),breakStartOffsetDays=rawPrimary?.pauseStartOffset?:0)).orEmpty() else emptyList()
  fun list(xs:List<TimeSpan>,title:String,prefix:String,tone:ShiftTone)=xs.mapIndexed{n,s->CalendarEntryUi(j.id+"/"+prefix+n,j.id,j.title,title,
    if(tone==ShiftTone.SIDE_JOB)"П" else k?.short.orEmpty(),tone,LocalTime.parse(s.start),LocalTime.parse(s.end),s.extra,false,originDate=d,personId=j.owner,
    zoneId=zone,breakMinutes=s.pause,isPrimary=false,breakStart=s.pauseStart?.let(LocalTime::parse),breakStartOffsetDays=s.pauseStartOffset)}
  primary+list(k?.segments.orEmpty(),"Часть смены","segment",k?.t?:ShiftTone.DAY)+
   list(m?.extras.orEmpty(),"Дополнительный интервал","extra",k?.t?.takeIf{it.isWork}?:ShiftTone.DAY)+list(m?.side.orEmpty(),"Подработка","side",ShiftTone.SIDE_JOB)
 }
 val conflict=jobs.groupBy{it.owner}.values.any{work->
  val intervals=work.flatMap{j->j.occurrences(data,d.minusDays(1))+j.occurrences(data,d)}.sortedBy { it.start.toInstant() }
  intervals.indices.any{i->intervals.drop(i+1).any{last->last.start.isBefore(intervals[i].end)&&minOf(last.end,intervals[i].end).isAfter(d.atStartOfDay(last.start.zone))}}
 }
 val choices=jobs.flatMap{j->(j.on(d).kinds+special.values).distinctBy{it.id}.map{CalendarShiftChoiceUi(it.id,j.id,it.name,it.short,it.t,it.color)}}
 val notes=jobs.mapNotNull{j->data.marker(j.id,d)?.note?.let{j.id to it}}.toMap()
 val edits=jobs.mapNotNull{j->data.marker(j.id,d)?.let{j.id}}.toSet()
 val scopes=jobs.filter{it.on(d).template=="MANUAL"}.associate{it.id to setOf(ScheduleEditScope.THIS_DAY)}
 return CalendarDayUi(d,entries,notes.values.firstOrNull(),edits.isNotEmpty(),Federal.label(d),conflict,choices,notes,edits,editScopesBySchedule=scopes)
}
private fun editDay(store:Store,c:ScheduleDayCommand){
 store.update{p->
  val j=p.jobs.firstOrNull{it.id==c.scheduleId}?:p.jobs.singleOrNull()?:error("Выбери график.")
  require(c.endDate>=c.date&&ChronoUnit.DAYS.between(c.date,c.endDate)<366){"Диапазон не может быть больше 366 дней."}
  if(c.action==ScheduleDayAction.CHANGE_SHIFT&&c.scope!=ScheduleEditScope.THIS_DAY){
   val id=c.shiftTypeId?:error("Выбери смену.");val old=j.on(c.date);
   val adjusted=when(old.template){
    "WEEKDAYS"->old.copy(week=old.week.mapValues{(d,k)->if(d==c.date.dayOfWeek.name)id else k})
    "MANUAL"->error("В ручном графике меняй дни по одному.")
    else->old.copy(cycle=old.cycle.toMutableList().also{if(it.isNotEmpty())it[Math.floorMod(ChronoUnit.DAYS.between(LocalDate.parse(old.anchor),c.date)+old.offset,it.size.toLong()).toInt()]=id})
   }
   require(old.kinds.any{it.id==id}||id in special){"Смена не найдена."}
   val target=if(c.scope==ScheduleEditScope.FROM_DATE) (j.patterns.filter{it.from!=c.date.toString()}+adjusted.copy(from=c.date.toString())) else listOf(adjusted.copy(from=null))
   return@update p.copy(jobs=p.jobs.map{if(it.id==j.id)j.copy(patterns=target) else it})
  }
  var next=p;var date=c.date
  while(date<=c.endDate){
   val m=next.marker(j.id,date)?:Marker(j.id,date.toString())
   val t=c.time?.let{TimeSpan(it.start.toString(),it.end.toString(),it.endOffsetDays,it.breakMinutes,it.breakStart?.toString(),it.breakStartOffsetDays)}
   next=when(c.action){
    ScheduleDayAction.CHANGE_SHIFT->next.edit(m.copy(selected=c.shiftTypeId?:error("Выбери смену.")))
    ScheduleDayAction.SET_COMPLETED->next.edit(m.copy(completed=c.completed?:!m.completed))
    ScheduleDayAction.ADD_WORK_INTERVAL->next.edit(m.copy(extras=m.extras+(t?:error("Укажи время."))))
    ScheduleDayAction.ADD_SIDE_JOB->next.edit(m.copy(side=m.side+(t?:error("Укажи время."))))
    ScheduleDayAction.ADD_VACATION->next.edit(m.copy(selected=EditorShiftIds.VACATION))
    ScheduleDayAction.ADD_SICK->next.edit(m.copy(selected=EditorShiftIds.SICK))
    ScheduleDayAction.ADD_OFF->next.edit(m.copy(selected=EditorShiftIds.OFF))
    ScheduleDayAction.SAVE_NOTE->next.edit(m.copy(note=c.note?.takeIf{it.isNotBlank()}))
    ScheduleDayAction.CHANGE_ACTUAL_TIME->next.edit(m.copy(actual=t,completed=true))
    ScheduleDayAction.REMINDER->next.copy(events=next.events+Event(date=date.toString(),title=c.note?.takeIf{it.isNotBlank()}?:"Напоминание о смене",reminder=true))
    ScheduleDayAction.RESET->next.edit(m.copy(selected=null,note=null,completed=false,actual=null,extras=emptyList(),side=emptyList()))
   };date=date.plusDays(1)
  };next
 }
}
