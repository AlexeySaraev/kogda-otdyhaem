package ru.kogdaotdyhaem.app.data

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import ru.kogdaotdyhaem.app.extras.Extras

val StoreJson=Json { encodeDefaults=true;ignoreUnknownKeys=false }
class Store(app:Application): AndroidViewModel(app){
 private val db=Room.databaseBuilder(app,LocalDatabase::class.java,"shifts.db").build()
 private val mutex=Mutex()
 private val _state=MutableStateFlow(Payload());val state=_state.asStateFlow()
 private val _loaded=MutableStateFlow(false);val loaded=_loaded.asStateFlow()
 private val _notice=MutableSharedFlow<String>(extraBufferCapacity=8);val notice=_notice.asSharedFlow()
 private val _loadError=MutableStateFlow(false);val loadError=_loadError.asStateFlow()
 private var loading:kotlinx.coroutines.Job?=null
 private var pendingExport:ByteArray?=null
 init{retryLoad()}
 fun retryLoad(){
   if(_loaded.value || loading?.isActive==true)return
   _loadError.value=false
   loading=viewModelScope.launch{
     try{_state.value=withContext(Dispatchers.IO){read()}}
     catch(e:CancellationException){throw e}
     catch(_:Exception){_loadError.value=true;return@launch}
     _loaded.value=true
     runCatching{Extras.refresh(getApplication<Application>())}
   }
 }
 fun stageExport(bytes:ByteArray){pendingExport=bytes}
 fun takeExport():ByteArray?=pendingExport.also{pendingExport=null}
 fun notify(msg:String){_notice.tryEmit(msg)}
 fun update(transform:(Payload)->Payload){viewModelScope.launch{mutate(transform)}}
 data class EditorWrite(val request:String,val saved:Boolean?=null)
 private val _editorWrite=MutableStateFlow<EditorWrite?>(null)
 val editorWrite=_editorWrite.asStateFlow()
 fun saveEditor(request:String,transform:(Payload)->Payload){
  if(_editorWrite.value?.saved==null && _editorWrite.value!=null)return
  _editorWrite.value=EditorWrite(request)
  viewModelScope.launch{_editorWrite.value=EditorWrite(request,mutate(transform))}
 }
 suspend fun mutate(transform:(Payload)->Payload):Boolean=mutex.withLock{
 if(!_loaded.value)return@withLock false
 try{val next=transform(_state.value);withContext(Dispatchers.IO){write(next)};_state.value=next;runCatching{Extras.refresh(getApplication<Application>())};true}
 catch(e:CancellationException){throw e}
 catch(e:Exception){_notice.emit(e.message?.takeIf{it.length<140}?:"Не удалось сохранить данные.");false}}
 private inline fun <reified T> list(rows:List<LocalDatabase.Record>,kind:String)=rows.filter{it.kind==kind}.map{StoreJson.decodeFromString<T>(it.body)}
 private fun read():Payload { val r=db.records().all()
  return Payload(list(r,"person"),list(r,"job"),list(r,"marker"),list(r,"event"),list(r,"pay"),list(r,"change"),list<Prefs>(r,"prefs").firstOrNull()?:Prefs()) }
 private fun write(p:Payload){db.records().replace(buildList{
  p.people.forEach{add(LocalDatabase.Record("person",it.id,StoreJson.encodeToString(Person.serializer(),it)))}
  p.jobs.forEach{add(LocalDatabase.Record("job",it.id,StoreJson.encodeToString(Job.serializer(),it)))}
  p.markers.forEach{add(LocalDatabase.Record("marker",it.key,StoreJson.encodeToString(Marker.serializer(),it)))}
  p.events.forEach{add(LocalDatabase.Record("event",it.id,StoreJson.encodeToString(Event.serializer(),it)))}
  p.pay.forEach{add(LocalDatabase.Record("pay",it.job,StoreJson.encodeToString(PayConfig.serializer(),it)))}
  p.changes.forEach{add(LocalDatabase.Record("change",it.id,StoreJson.encodeToString(PayChange.serializer(),it)))}
  add(LocalDatabase.Record("prefs","local",StoreJson.encodeToString(Prefs.serializer(),p.prefs)))
 })}
}
