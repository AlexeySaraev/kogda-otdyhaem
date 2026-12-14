package ru.kogdaotdyhaem.app

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import ru.kogdaotdyhaem.app.data.*
import ru.kogdaotdyhaem.app.domain.*
import ru.kogdaotdyhaem.app.ui.schedule.ShiftTone
import java.time.*
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

private val locale=Locale.forLanguageTag("ru-RU")
fun LocalDate.shortRu():String=format(DateTimeFormatter.ofPattern("d MMM",locale))
fun LocalDate.fullRu():String=format(DateTimeFormatter.ofPattern("EEEE, d MMMM",locale))
fun YearMonth.ruMonth():String=format(DateTimeFormatter.ofPattern("LLLL yyyy",locale)).replaceFirstChar{it.titlecase(locale)}
fun minutesRu(n:Long):String=if(n%60==0L)"${n/60} ч" else if(n<60)"$n мин" else "${n/60} ч ${n%60} мин"
@Composable fun Block(title:String,subtitle:String?=null,content:@Composable ColumnScope.()->Unit={}){
 Card(Modifier.fillMaxWidth(),colors=CardDefaults.cardColors(containerColor=MaterialTheme.colorScheme.surfaceVariant)){
  Column(Modifier.padding(17.dp),verticalArrangement=Arrangement.spacedBy(9.dp)){
   Text(title,style=MaterialTheme.typography.titleLarge);subtitle?.let{Text(it,style=MaterialTheme.typography.bodyMedium)};content()
  }
 }
}
@Composable fun EmptyContent(title:String,body:String,label:String?=null,onClick:()->Unit={}){
 Column(Modifier.fillMaxSize().padding(28.dp),verticalArrangement=Arrangement.Center){
  Text(title,style=MaterialTheme.typography.headlineSmall);Spacer(Modifier.height(8.dp));Text(body)
  if(label!=null){Spacer(Modifier.height(16.dp));Button(onClick){Text(label)}}
 }
}
@Composable fun HomeScreen(data:Payload,today:LocalDate,onNew:()->Unit,onDay:(LocalDate)->Unit,onTogether:()->Unit,onFinance:()->Unit){
 if(data.jobs.isEmpty()){EmptyContent("Когда отдыхаем?","Добавь график. Календарь покажет ближайшую смену и выходной.","Создать график",onNew);return}
 val mine=data.people.firstOrNull()?.id
 val jobs=data.jobs.filter{it.owner==mine}.ifEmpty{data.jobs}
 val search=(0..60).map{today.plusDays(it.toLong())};val todayRows=jobs.flatMap{it.occurrences(data,today)}
 val overnight=jobs.flatMap{it.occurrences(data,today.minusDays(1))}.any{it.end.toLocalDate()==today&&it.end.toLocalTime()>LocalTime.MIDNIGHT}
 val next=search.drop(1).firstOrNull{d->jobs.any{it.occurrences(data,d).isNotEmpty()}}
 val off=search.drop(1).firstOrNull{d->jobs.all{j->j.kind(data,d)?.t==ShiftTone.OFF&&j.occurrences(data,d).isEmpty()&&j.occurrences(data,d.minusDays(1)).none{it.end.toLocalDate()==d&&it.end.toLocalTime()>LocalTime.MIDNIGHT}}}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Text(today.fullRu(),style=MaterialTheme.typography.titleMedium,color=MaterialTheme.colorScheme.primary)
  Block(when{todayRows.isNotEmpty()->"Сегодня работаешь";overnight->"Утром заканчивается смена";jobs.any{it.kind(data,today)==null}->"График на сегодня не задан";else->"На сегодня рабочих смен нет"}){
   todayRows.forEach{Text("${it.start.toLocalTime()} – ${it.end.toLocalTime()}${if(it.end.toLocalDate()!=it.start.toLocalDate())" на следующий день" else ""} · ${minutesRu(it.minutes)}")}
   TextButton(onClick={onDay(today)}){Text("Открыть день")}
  }
  Block("Что дальше"){
   Text(if(next!=null)"Следующая смена: ${next.shortRu()}" else "Нет смен в следующие 60 дней.")
   Text(if(off!=null)"Выходной: ${off.shortRu()}" else "Нет подтверждённых выходных в следующие 60 дней.")
  }
  Block("Когда отдыхаете вместе?","Сравни графики нескольких людей, даже если у них разные часовые пояса."){
   Button(onTogether){Text("Найти время вместе")}
  }
  Block("Доход по сменам","Посмотри план и отметь фактически отработанное."){
   OutlinedButton(onFinance){Text("К расчёту")}
  }
  TextButton(onNew){Text("Добавить график")}
 }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable fun TogetherScreen(p:Payload,today:LocalDate,store:Store,onDay:(LocalDate)->Unit){
 val availablePeople=p.people.filter{person->p.jobs.any{it.owner==person.id}}
 if(availablePeople.size<2){EmptyContent("Добавь второй график","Полный общий выходной — день без пересечений с рабочими сменами у обоих. Добавь второй профиль и график в разделе «Ещё».");return}
 var selected by remember(availablePeople){mutableStateOf(availablePeople.take(2).map{it.id}.toSet())}
 var month by remember{mutableStateOf(YearMonth.from(today))}
 var zoneText by remember{mutableStateOf(ZoneId.systemDefault().id)}
 var timeStart by remember{mutableStateOf("18:00")};var timeEnd by remember{mutableStateOf("23:00")}
 var min by remember{mutableStateOf("120")};var excluded by remember{mutableStateOf("")}
 var onlyWeekend by remember{mutableStateOf(false)};var runMin by remember{mutableIntStateOf(1)}
 var found by remember{mutableStateOf<List<FreeWindow>?>(null)}
 var eventDay by remember{mutableStateOf<LocalDate?>(null)};var eventName by remember{mutableStateOf("")}
 val zone=runCatching{ZoneId.of(zoneText)}.getOrDefault(ZoneId.systemDefault())
 val from=month.atDay(1);val to=month.atEndOfMonth()
 val people=remember(p,selected,month){availabilityGroup(p,selected,from,to.plusDays(40))}
 var quickAfter by rememberSaveable{mutableStateOf("17:00")}
 var quickMinutes by rememberSaveable{mutableStateOf("180")}
 var quickWindows by remember(p,selected,zoneText){mutableStateOf<List<FreeWindow>?>(null)}
 var quickError by remember(selected,zoneText){mutableStateOf<String?>(null)}
 val dataDays=remember(people,zone,month){if(people.size<2)emptyList()else CommonAvailability.fullDays(from,to,zone,people)}
 val runs=remember(dataDays,runMin,onlyWeekend){CommonAvailability.consecutiveRuns(dataDays.filter{!onlyWeekend||it.dayOfWeek.value>=6}).filter{it.length>=runMin}}
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Block("Кто отдыхает вместе?"){FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp)){availablePeople.forEach{person->FilterChip(person.id in selected,{selected=if(person.id in selected)selected-person.id else selected+person.id;found=null},{Text(person.name)})}}
   OutlinedTextField(zoneText,{zoneText=it;found=null},label={Text("Часовой пояс расчёта")},singleLine=true)
   if(runCatching{ZoneId.of(zoneText)}.isFailure)Text("Некорректный пояс. Пока используется пояс телефона.",color=MaterialTheme.colorScheme.error)
  }
  Block("Когда увидимся?","Покажем до трёх ближайших совпадений за 60 дней, начиная с текущего времени.") {
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    OutlinedTextField(quickAfter,{quickAfter=it;quickWindows=null;quickError=null},Modifier.weight(1f),
     label={Text("Не раньше (ЧЧ:ММ)")},singleLine=true)
    OutlinedTextField(quickMinutes,{quickMinutes=it;quickWindows=null;quickError=null},Modifier.weight(1f),
     label={Text("Минимум минут")},singleLine=true,keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number))
   }
   quickError?.let{Text(it,color=MaterialTheme.colorScheme.error)}
   Button(enabled=selected.size>=2&&runCatching{ZoneId.of(zoneText)}.isSuccess,onClick={
    val after=quickAfter.trim().takeIf{it.matches(Regex("[0-9]{2}:[0-9]{2}"))}?.let{runCatching{LocalTime.parse(it)}.getOrNull()}
    val minutes=quickMinutes.trim().toLongOrNull()
    if(after==null||minutes==null||minutes !in 1..1440){
     quickError="Укажи время в формате ЧЧ:ММ и от 1 до 1440 минут."
    }else{
     quickError=null
     val now=Instant.now()
     val firstDay=now.atZone(zone).toLocalDate()
     val group=availabilityGroup(p,selected,firstDay,firstDay.plusDays(59))
     quickWindows=CommonAvailability.nextFreeHours(now,zone,group,after,Duration.ofMinutes(minutes))
    }
   }){Text("Найти ближайшие окна")}
   if(selected.size<2)Text("Выбери не меньше двух участников.")
   quickWindows?.let{windows->
    if(windows.isEmpty())Text("За 60 дней нет подходящих окон. Попробуй меньше минут или более раннее время.")
    windows.forEach{w->
     val start=w.start.atZone(zone)
     val end=w.end.atZone(zone)
     val endClock=if(end.toLocalDate()>start.toLocalDate()&&end.toLocalTime()==LocalTime.MIDNIGHT)"24:00" else end.toLocalTime().toString()
     TextButton(onClick={onDay(w.date)}){Text("${w.date.fullRu()} · ${start.toLocalTime()} – $endClock · ${minutesRu(w.duration.toMinutes())}")}
    }
   }
  }
  Block(month.ruMonth(),if(selected.size<2)"Выбери не меньше двух участников." else "Дней, когда нет работы ни у кого: ${dataDays.size}."){
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedButton({month=month.minusMonths(1);found=null}){Text("Предыдущий")};OutlinedButton({month=month.plusMonths(1);found=null}){Text("Следующий")}}
   val first=dataDays.firstOrNull{it>=today};if(first!=null)Text("Ближайший в этом месяце: ${first.shortRu()} · через ${ChronoUnit.DAYS.between(today,first)} дн.")
   CommonAvailability.consecutiveRuns(dataDays).maxByOrNull{it.length}?.let{Text("Самая длинная серия: ${it.length} дн.")}
   Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){(1..3).forEach{n->FilterChip(runMin==n,{runMin=n},{Text("$n дн.")})}}
   FilterChip(onlyWeekend,{onlyWeekend=!onlyWeekend},{Text("Только суббота и воскресенье")})
   if(runs.isEmpty())Text("По этому фильтру ничего не нашлось.")
   runs.forEach{r->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
    TextButton(onClick={onDay(r.start)}){Text(if(r.length==1L)r.start.shortRu() else "${r.start.shortRu()} – ${r.endInclusive.shortRu()}")}
    TextButton(onClick={eventDay=r.start;eventName=""}){Text("План")}
   }}
  }
  Block("Свободные часы","Задай окно поиска и минимальную продолжительность. Можно указать окно через полночь."){
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedTextField(timeStart,{timeStart=it;found=null},Modifier.weight(1f),label={Text("С")},singleLine=true);OutlinedTextField(timeEnd,{timeEnd=it;found=null},Modifier.weight(1f),label={Text("До")},singleLine=true)}
   OutlinedTextField(min,{min=it;found=null},label={Text("Не меньше, минут")},singleLine=true)
   OutlinedTextField(excluded,{excluded=it;found=null},label={Text("Исключить даты через запятую")},placeholder={Text("2027-01-05, 2027-01-10")},singleLine=true)
   Button(enabled=people.size>=2,onClick={runCatching{val n=min.toLong();require(n in 1..1440){"От 1 до 1440 минут."};CommonAvailability.freeHours(from,to,zone,people,LocalTime.parse(timeStart),LocalTime.parse(timeEnd),Duration.ofMinutes(n),excluded.split(',').map{it.trim()}.filter{it.isNotBlank()}.map(LocalDate::parse).toSet())}.onSuccess{found=it}.onFailure{store.notify("Проверь время ЧЧ:ММ, минуты и даты ГГГГ-ММ-ДД.")}}){Text("Найти время")}
   found?.let{windows->if(windows.isEmpty())Text("Подходящих интервалов нет.")else{
    Text("Всего найдено: ${windows.size}");windows.take(50).forEach{w->TextButton(onClick={onDay(w.date)}){Text("${w.date.shortRu()} · ${w.start.atZone(zone).toLocalTime()} – ${w.end.atZone(zone).toLocalTime()} · ${minutesRu(w.duration.toMinutes())}")}}
   }}
  }
 }
 eventDay?.let{d->AlertDialog(onDismissRequest={eventDay=null},title={Text("План на ${d.shortRu()}")},text={OutlinedTextField(eventName,{eventName=it},label={Text("Что планируете?")})},confirmButton={TextButton(enabled=eventName.isNotBlank(),onClick={val title=eventName;store.update{it.copy(events=it.events+Event(date=d.toString(),title=title))};eventDay=null}){Text("Сохранить")}},dismissButton={TextButton(onClick={eventDay=null}){Text("Отмена")}})}
}


private fun availabilityGroup(p:Payload,selected:Set<String>,from:LocalDate,to:LocalDate):List<AvailabilityPerson> =
 p.people.filter{it.id in selected}.map{person->
  val commute=Duration.ofMinutes(p.prefs.commute.toLong())
  AvailabilityPerson(
   p.jobs.filter{it.owner==person.id}.map{it.toAvailabilitySchedule(p,from,to)},
   AvailabilitySettings(p.prefs.vacationFree,p.prefs.sickFree,p.prefs.recoveryAfter?.let{runCatching{LocalTime.parse(it)}.getOrNull()},commute,commute)
  )
 }
