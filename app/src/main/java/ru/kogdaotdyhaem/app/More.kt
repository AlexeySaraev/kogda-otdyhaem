package ru.kogdaotdyhaem.app

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import ru.kogdaotdyhaem.app.data.*
import java.time.*

@OptIn(ExperimentalLayoutApi::class)
@Composable fun MoreScreen(p:Payload,store:Store,onNew:()->Unit,onEdit:(String)->Unit,onShare:()->Unit){
 var person by remember{mutableStateOf<Person?>(null)};var personName by remember{mutableStateOf("")}
 var confirm by remember{mutableStateOf<Pair<String,String>?>(null)}
 var about by remember{mutableStateOf(false)}
 var recovery by remember{mutableStateOf(p.prefs.recoveryAfter.orEmpty())}
 val request=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){ok->
  if(ok)store.update{it.copy(prefs=it.prefs.copy(notify=true))}
  else store.notify("Уведомления не разрешены. Графики продолжат работать без них.")
 }
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  Block("Профили","Профили локальные. Не нужны телефоны или аккаунты."){
   p.people.forEach{v->Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
    Text(v.name,Modifier.weight(1f));TextButton({person=v;personName=v.name}){Text("Изменить")};TextButton({confirm="profile" to v.id}){Text("Удалить")}
   }}
   Button({person=Person(name="");personName=""}){Text("Добавить человека")}
  }
  Block("Графики"){
   p.jobs.forEach{j->
    Column(verticalArrangement=Arrangement.spacedBy(4.dp)){
     Text(j.title,style=MaterialTheme.typography.titleMedium);Text(p.people.firstOrNull{it.id==j.owner}?.name.orEmpty())
     Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedButton({onEdit(j.id)}){Text("Настроить")};TextButton({confirm="job" to j.id}){Text("Удалить")}}
     if(j.on(LocalDate.now()).template=="WEEKDAYS"){
      PrefRow("Учесть календарь РФ (2026–2027)",j.on(LocalDate.now()).federal){enabled->store.update { d->d.copy(jobs=d.jobs.map{if(it.id!=j.id)it else it.copy(patterns=it.patterns.map{x->x.copy(federal=enabled)})}) }}
     }
    }
   }
   Button(onNew){Text("Новый график")};OutlinedButton(onShare){Text("Обмен и резервная копия")}
  }
  Block("Внешний вид"){
    FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){mapOf("system" to "Как в системе","light" to "Светлая","dark" to "Тёмная").forEach{(k,v)->FilterChip(p.prefs.theme==k,{store.update{it.copy(prefs=it.prefs.copy(theme=k))}},{Text(v)})}}
    PrefRow("Неделя начинается в понедельник",p.prefs.monday){checked->store.update{it.copy(prefs=it.prefs.copy(monday=checked))}}
  }
  Block("Доступность для совместного отдыха"){
   PrefRow("Отпуск считается свободным",p.prefs.vacationFree){ v->store.update{it.copy(prefs=it.prefs.copy(vacationFree=v))} }
   PrefRow("Больничный считается свободным",p.prefs.sickFree){ v->store.update{it.copy(prefs=it.prefs.copy(sickFree=v))} }
   OutlinedTextField(recovery,{recovery=it},label={Text("Доступность после отсыпного, ЧЧ:ММ")},placeholder={Text("Пусто: весь день занят")},singleLine=true)
   TextButton(onClick={if(recovery.isBlank()||runCatching{LocalTime.parse(recovery)}.isSuccess)store.update{it.copy(prefs=it.prefs.copy(recoveryAfter=recovery.takeIf(String::isNotBlank)))} else store.notify("Укажи время в формате ЧЧ:ММ.")}){Text("Сохранить время")}
   Text("Запас на дорогу: ${p.prefs.commute} минут до и после")
   FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf(0,15,30,45,60).forEach{n->FilterChip(n==p.prefs.commute,{store.update{it.copy(prefs=it.prefs.copy(commute=n))}},{Text("$n мин")})}}
  }
  Block("Напоминания","При выключенной экономии батареи уведомления точнее. Точное время не гарантируется."){
   PrefRow("Уведомления о ближайшей смене",p.prefs.notify){v->
    if(v&&Build.VERSION.SDK_INT>=33)request.launch(Manifest.permission.POST_NOTIFICATIONS)
    else store.update{it.copy(prefs=it.prefs.copy(notify=v))}
   }
   FlowRow(horizontalArrangement=Arrangement.spacedBy(6.dp)){listOf(15,30,60,120).forEach{n->FilterChip(n==p.prefs.reminderMinutes,{store.update{it.copy(prefs=it.prefs.copy(reminderMinutes=n))}},{Text("За $n мин")})}}
  }
  Block("Планы"){
   if(p.events.isEmpty())Text("Пока нет планов. Их можно добавить во вкладке «Вместе».")
   p.events.sortedBy{it.date}.forEach{v->Row(Modifier.fillMaxWidth()){
    Text("${v.date} · ${v.title}",Modifier.weight(1f));TextButton({store.update{it.copy(events=it.events.filterNot{e->e.id==v.id})}}){Text("Убрать")}
   }}
  }
  Block("Конфиденциальность"){
   Text("Графики, настройки и доходы хранятся на устройстве. Серверные аккаунты, реклама и аналитика не используются. Скопируй важное в резервную копию перед удалением.")
   TextButton({about=true}){Text("О приложении и данных")}
   TextButton({confirm="all" to ""}){Text("Очистить локальные данные",color=MaterialTheme.colorScheme.error)}
  }
 }
 person?.let{u->AlertDialog(onDismissRequest={person=null},title={Text("Имя профиля")},text={OutlinedTextField(personName,{personName=it.take(60)},label={Text("Имя или псевдоним")},singleLine=true)},confirmButton={TextButton(enabled=personName.isNotBlank(),onClick={val name=personName.trim();store.update { it.copy(people=it.people.filterNot{v->v.id==u.id}+u.copy(name=name)) };person=null}){Text("Сохранить")}},dismissButton={TextButton({person=null}){Text("Отмена")}})}
 confirm?.let{(mode,id)->AlertDialog(onDismissRequest={confirm=null},title={Text(if(mode=="all")"Удалить все данные?"else"Удалить локальную запись?")},text={Text("Удаление уберёт связанные графики, исключения и финансовые записи. Вернуть их можно только из резервной копии.")},confirmButton={TextButton({
  confirm=null;store.update{s->
    if(mode=="all")Payload()
    else{val owned=if(mode=="profile")s.jobs.filter{it.owner==id}.map{it.id}.toSet()else setOf(id);s.copy(people=if(mode=="profile")s.people.filterNot{it.id==id}else s.people,jobs=s.jobs.filterNot{it.id in owned},markers=s.markers.filterNot{it.job in owned},pay=s.pay.filterNot{it.job in owned},changes=s.changes.filterNot{it.job in owned})}
   }
 }){Text("Удалить")}},dismissButton={TextButton({confirm=null}){Text("Отмена")}})}
 if(about)AlertDialog(onDismissRequest={about=false},title={Text("Когда отдыхаем?")},text={Text("Версия 0.1.1. Данные не отправляются на сервер. Уведомления и выбранные файлы доступны только после действия пользователя. Отправленные файлы содержат снимок графика и не синхронизируются. Удалить записи можно здесь или через настройки Android.")},confirmButton={TextButton({about=false}){Text("Закрыть")}})
}
@Composable private fun PrefRow(name:String,checked:Boolean,set:(Boolean)->Unit){Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){Text(name,Modifier.weight(1f));Switch(checked,set)}}
