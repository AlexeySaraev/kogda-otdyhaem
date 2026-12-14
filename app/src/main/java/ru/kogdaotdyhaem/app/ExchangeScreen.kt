package ru.kogdaotdyhaem.app

import android.content.Intent
import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import ru.kogdaotdyhaem.app.data.*
import ru.kogdaotdyhaem.app.exchange.*
import ru.kogdaotdyhaem.app.ui.schedule.*
import java.io.ByteArrayOutputStream
import java.time.*
import kotlin.math.min

@OptIn(ExperimentalLayoutApi::class)
@Composable fun ExchangeScreen(p:Payload,store:Store,back:()->Unit){
 val ctx=LocalContext.current;val scope=rememberCoroutineScope()
 var selected by remember(p.jobs){mutableStateOf(p.jobs.firstOrNull()?.id)}
 var month by remember{mutableStateOf(YearMonth.now())};var overrides by remember{mutableStateOf(false)};var sign by remember{mutableStateOf(true)}
 var qr by remember{mutableStateOf<Bitmap?>(null)};var preview by remember{mutableStateOf<SharedSchedule?>(null)}
 var restored by remember{mutableStateOf<Payload?>(null)};var encoded by remember{mutableStateOf<ByteArray?>(null)}
 var passMode by remember{mutableStateOf<String?>(null)};var pass by remember{mutableStateOf("")}
 var work by remember{mutableStateOf(false)};var review by remember{mutableStateOf(false)}
 val job=p.jobs.firstOrNull{it.id==selected}
 fun runTask(action:suspend ()->Unit){if(work)return;scope.launch{
  work=true;try{action()}catch(e:CancellationException){throw e}catch(e:Exception){store.notify(e.message?.takeIf{it.length<180}?:"Не удалось обработать файл.")}finally{work=false}
 }}
 val file=rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()){res->
  val uri=res.data?.data;val data=store.takeExport()
  if(uri!=null&&data==null)store.notify("Экспорт был прерван. Создай файл ещё раз.")
  if(uri!=null&&data!=null)runTask{withContext(Dispatchers.IO){ctx.contentResolver.openOutputStream(uri,"wt")?.use{it.write(data)}?:error("Не удалось открыть выбранное место.")};store.notify("Файл сохранён.")}
 }
 fun save(data:ByteArray,mime:String,n:String){
  store.stageExport(data)
  try{file.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).setType(mime).addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_TITLE,n))}
  catch(e:Exception){store.takeExport();throw e}
 }
 val picker=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)runTask{preview=withContext(Dispatchers.IO){ctx.contentResolver.openInputStream(uri)?.use(ScheduleExchange::read)?:error("Не удалось прочитать файл.")}}}
 val picture=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)runTask{preview=withContext(Dispatchers.IO){val content=ctx.contentResolver.openInputStream(uri)?.use{QrRenderer.decode(it)}?:error("Не удалось прочитать изображение.");ScheduleExchange.fromQrText(content)}}}
 val camera=rememberLauncherForActivityResult(ActivityResultContracts.TakePicturePreview()){bitmap->if(bitmap!=null)runTask{preview=withContext(Dispatchers.Default){ScheduleExchange.fromQrText(QrRenderer.decode(bitmap))}}}
 val restore=rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()){uri->if(uri!=null)runTask{
  val bytes=withContext(Dispatchers.IO){ctx.contentResolver.openInputStream(uri)?.use(BackupExchange::readBytes)?:error("Не удалось прочитать копию.")}
  if(BackupExchange.requiresPassword(bytes)){encoded=bytes;pass="";passMode="read"}
  else restored=withContext(Dispatchers.Default){validateBackup(StoreJson.decodeFromString<Payload>(BackupExchange.decode(bytes)))}
 }}
 fun monthEvents(j:Job)= (1..month.lengthOfMonth()).flatMap{n->val d=month.atDay(n);j.occurrences(p,d).map{ExportEvent(it.kind?.name?:"Смена",it.start,it.end)}}
 fun monthPicture(j:Job)=CalendarSnapshot(j.title,month,(1..month.lengthOfMonth()).map{n->val d=month.atDay(n);val k=j.kind(p,d);CalendarDay(d,k?.short.orEmpty(),(k?.color?:0xff27695fL).toInt())},includeSignature=sign,mondayFirst=p.prefs.monday)
 Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
  TextButton(back){Text("Назад")};Text("Обмен и резервная копия",style=MaterialTheme.typography.headlineSmall)
  Block("Передать график","Это снимок на выбранный месяц. В файле графика нет ставок, доходов или заметок. Не вставляй личные данные в название."){
   FlowRow(horizontalArrangement=Arrangement.spacedBy(7.dp)){p.jobs.forEach{j->FilterChip(j.id==selected,{selected=j.id},{Text(j.title)})}}
   Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedButton({month=month.minusMonths(1)}){Text("Назад")};Text(month.ruMonth(),Modifier.padding(top=10.dp));OutlinedButton({month=month.plusMonths(1)}){Text("Вперёд")}}
   Row{Checkbox(overrides,{overrides=it});Text("Передать исключения этого месяца",Modifier.padding(top=12.dp))}
   Row{Checkbox(sign,{sign=it});Text("Подписать изображение названием приложения",Modifier.padding(top=12.dp))}
   if(job==null)Text("Нет графиков для передачи.")
   else FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){
    OutlinedButton(enabled=!work,onClick={runTask{save(withContext(Dispatchers.Default){ScheduleExchange.encode(job.toShared(p,month,overrides))},"application/octet-stream","grafik.krsh")}}){Text("Файл графика")}
    OutlinedButton(enabled=!work,onClick={runTask{qr=withContext(Dispatchers.Default){QrRenderer.render(ScheduleExchange.toQrText(job.toShared(p,month,overrides)))}}}){Text("Показать QR")}
    OutlinedButton(enabled=!work,onClick={runTask{save(withContext(Dispatchers.Default){CalendarExport.toIcs(monthEvents(job),title=job.title).toByteArray()},"text/calendar","grafik.ics")}}){Text("ICS")}
    OutlinedButton(enabled=!work,onClick={runTask{save(withContext(Dispatchers.Default){ByteArrayOutputStream().use{out->CalendarRender.writePdf(monthPicture(job),out);out.toByteArray()}},"application/pdf","kalendar.pdf")}}){Text("PDF")}
    OutlinedButton(enabled=!work,onClick={runTask{save(withContext(Dispatchers.Default){ByteArrayOutputStream().use{out->CalendarRender.writePng(monthPicture(job),out);out.toByteArray()}},"image/png","kalendar.png")}}){Text("Картинка")}
    OutlinedButton(enabled=!work,onClick={runTask{val text=withContext(Dispatchers.Default){CalendarExport.toText(monthEvents(job),job.title,sign)};ctx.startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,text),"Поделиться графиком"))}}){Text("Поделиться текстом")}
   }
  }
  Block("Получить график","Перед добавлением покажем, что лежит в файле."){
   FlowRow(horizontalArrangement=Arrangement.spacedBy(8.dp)){OutlinedButton(enabled=!work,onClick={picker.launch(arrayOf("*/*"))}){Text("Открыть файл")};OutlinedButton(enabled=!work,onClick={picture.launch(arrayOf("image/*"))}){Text("QR из файла")};OutlinedButton(enabled=!work,onClick={runTask{camera.launch(null)}}){Text("Снять QR")}}
  }
  Block("Резервная копия","Включает профили, смены, заметки, планы и финансы. Если файл будут хранить другие, защити его паролем."){
   OutlinedButton(enabled=!work,onClick={passMode="write";pass=""}){Text("Создать копию")}
   OutlinedButton(enabled=!work,onClick={restore.launch(arrayOf("*/*"))}){Text("Открыть копию")}
  }
  if(work)CircularProgressIndicator()
 }
 qr?.let{bmp->AlertDialog(onDismissRequest={qr=null},title={Text("QR графика")},text={Image(bmp.asImageBitmap(),"QR-код выбранного графика",Modifier.fillMaxWidth())},confirmButton={TextButton({qr=null}){Text("Готово")}})}
 preview?.let{s->AlertDialog(onDismissRequest={preview=null},title={Text("Импорт: ${s.name}")},text={Text("Пояс: ${s.zoneId}\nТипов смен: ${s.shiftTypes.size}\nИсключений: ${s.overrides.size}.\nФинансов и заметок в файле нет.")},confirmButton={Column{
  TextButton(onClick={preview=null;store.update{data->val person=data.people.firstOrNull()?:Person(name="Я");val (j,edits)=s.toJob(person.id);data.copy(people=if(data.people.isEmpty())listOf(person)else data.people,jobs=data.jobs+j,markers=data.markers+edits)}}){Text("Добавить новый")}
  if(job!=null)TextButton(onClick={review=true}){Text("Заменить «${job.title}»")}
 }},dismissButton={TextButton({preview=null}){Text("Отмена")}})}
 if(review&&preview!=null&&job!=null)AlertDialog(onDismissRequest={review=false},title={Text("Заменить выбранный график?")},text={Text("Шаблон будет заменён. Отработанное время, финансы и заметки сохранятся; импортированные исключения будут добавлены.")},confirmButton={TextButton({val s=preview!!;preview=null;review=false;store.update { data->val (j,edits)=s.toJob(job.owner,job.id);val combined=edits.fold(data.markers){arr,m->val old=arr.firstOrNull{it.key==m.key};arr.filterNot{it.key==m.key}+(old?.copy(selected=m.selected)?:m)};data.copy(jobs=data.jobs.map{if(it.id==job.id)j else it},markers=combined)}}){Text("Заменить")}},dismissButton={TextButton({review=false}){Text("Отмена")}})
 passMode?.let{mode->AlertDialog(onDismissRequest={passMode=null;pass=""},title={Text(if(mode=="read")"Пароль копии"else"Защита резервной копии")},text={Column{if(mode=="write")Text("Оставь поле пустым для незашифрованной копии.");OutlinedTextField(pass,{pass=it},label={Text("Пароль")},visualTransformation=PasswordVisualTransformation(),keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Password))}},confirmButton={TextButton(enabled=mode=="write"||pass.isNotEmpty(),onClick={val key=pass.takeIf{it.isNotEmpty()}?.toCharArray();pass="";passMode=null;runTask{
  try{if(mode=="write"){val bytes=withContext(Dispatchers.Default){BackupExchange.encode(StoreJson.encodeToString(Payload.serializer(),p),key)};save(bytes,"application/octet-stream","kogda-otdyhaem.krbak")}
  else restored=withContext(Dispatchers.Default){validateBackup(StoreJson.decodeFromString<Payload>(BackupExchange.decode(encoded?:error("Копия не выбрана."),key)))}
  }finally{key?.fill(' ');encoded=null}
 }}){Text(if(mode=="write")"Подготовить" else "Открыть")}},dismissButton={TextButton({passMode=null;pass=""}){Text("Отмена")}})}
 restored?.let{v->AlertDialog(onDismissRequest={restored=null},title={Text("Заменить локальные данные?")},text={Text("В копии: ${v.people.size} профилей, ${v.jobs.size} графиков, ${v.markers.size} отмеченных дней. После подтверждения текущие данные будут заменены.")},confirmButton={TextButton({restored=null;store.update{v.copy(prefs=v.prefs.copy(notify=false))}}){Text("Восстановить")}},dismissButton={TextButton({restored=null}){Text("Отмена")}})}
}
