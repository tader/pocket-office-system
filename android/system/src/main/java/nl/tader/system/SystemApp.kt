package nl.tader.system

import android.app.AlertDialog
import android.content.*
import android.graphics.*
import android.graphics.drawable.Drawable
import android.os.*
import android.text.*
import android.view.*
import android.widget.*
import nl.tader.toolkit.*
import nl.tader.bridge.Engine
import org.json.*
import java.util.concurrent.Executors

class SystemApp(private val openDocument:(JSONObject)->Unit):EpocApp {
 override val name="System"
 override fun create(host:EpocHost):View {
  val files=SystemFiles(host,openDocument)
  host.commands(files.menuCommands())
  return host.shell(name,files,listOf("system.settings","system.recent","system.new-file","system.new-folder","system.store").map{files.command(it)},files)
 }
}

private class SystemFiles(val host:EpocHost,val openDocument:(JSONObject)->Unit):LinearLayout(host.activity),FeedbackContextProvider,AgentContextProvider,SyncRefreshProvider,EpocCommandProvider,EpocStatusProvider{
 override fun refreshFromSync(){refresh()}
 override fun agentContext():JSONObject=JSONObject().put("kind","system").put("label","System").put("refs",JSONObject().put("folder",folder).put("itemKey",selectedKey))
 override fun feedbackContext()=JSONObject().put("folder",folder).put("selectedItem",selectedKey).put("recent",showRecent)

 private val commands by lazy { listOf(
  EpocCommand("Openen",id="system.open",shortcutLabel="Enter",enabledNow={selected()!=null}){openSelected()},
  EpocCommand("Nieuw bestand",id="system.new-file",menuPath=listOf("Nieuw"),shortcutKey=KeyEvent.KEYCODE_N,shortcutLabel="Ctrl+N"){newFile()},
  EpocCommand("Nieuwe map",id="system.new-folder",menuPath=listOf("Nieuw"),shortcutKey=KeyEvent.KEYCODE_F,shortcutLabel="Ctrl+F"){newFolder()},
  EpocCommand("Appwinkel",id="system.store",group="Extra",shortcutKey=KeyEvent.KEYCODE_A,shortcutShift=true,shortcutLabel="Ctrl+Shift+A"){host.activity.startActivity(Intent(host.activity,nl.tader.system.store.AppStoreActivity::class.java))},
  EpocCommand("Android-app toevoegen",id="system.android",menuPath=listOf("Nieuw")){addAndroidApp()},
  EpocCommand("App-snelkoppeling toevoegen",id="system.suite",menuPath=listOf("Nieuw")){addSuiteApp()},
  EpocCommand("Aan app-balk toevoegen",id="dock.pin",group="Bewerken",enabledNow={selected()?.let{it.optString("kind") in listOf("app","launch","document","pin")&&it.optString("key") !in pendingCreates}==true}){pinSelected()},
  EpocCommand("Verplaatsen naar…",id="system.move",group="Bewerken",enabledNow={selected()?.let{it.optString("kind")!="pin"&&!itemBusy(it)}==true}){moveSelected()},
  EpocCommand("Naam wijzigen…",id="system.rename",group="Bestand",enabledNow={canRename()}){renameSelected()},
  EpocCommand("Verwijderen…",id="system.delete",group="Bestand",shortcutKey=KeyEvent.KEYCODE_D,shortcutLabel="Delete / Ctrl+D",enabledNow={selected()?.let{!itemBusy(it)}==true}){removeSelected()},
  EpocCommand("Bovenliggende map",id="system.up",group="Beeld",shortcutLabel="Backspace",enabledNow={showRecent||folder.isNotEmpty()}){up()},
  EpocCommand("Map openen",id="system.folder",group="Bestand"){openFolder()},
  EpocCommand("Vernieuwen",id="system.refresh",group="Beeld",enabledNow={!loading}){refresh()},
  EpocCommand("Recente bestanden",id="system.recent",group="Bestand",menuPath=listOf("Lijst"),checkedNow={showRecent}){recent()},
  EpocCommand("Lijstweergave",id="system.list-view",group="Beeld",shortcutKey=KeyEvent.KEYCODE_L,shortcutShift=true,shortcutLabel="Ctrl+Shift+L",checkedNow={listMode}){toggleList()},
  EpocCommand("Instellingen",id="system.settings",group="Extra"){GlobalSettings.show(host.activity)},
  EpocCommand("Feedbacksprints",id="system.feedback-sprints",group="Extra"){GlobalSettings.sprints?.invoke(host.activity)},
  EpocCommand("Taal",id="system.language",group="Extra"){Ui.choose(host.activity)}
 ) }
 override fun menuCommands()=commands
 fun command(id:String)=commands.single{it.id==id}
 override fun statusText():CharSequence=if(loading||appsLoading)Ui.text("Laden…")else Ui.format("%1\$d items",visible.size)
 private fun itemBusy(item:JSONObject):Boolean{val key=item.optString("key");return key in pendingRenames||key in pendingMoves||key in pendingDeletes||key in pendingCreates}
 private fun canRename():Boolean {val item=selected()?:return false;if(itemBusy(item))return false;return item.optString("kind") in listOf("folder","launch")||item.optJSONObject("document")?.optString("kind") in listOf("word","sheet")}
 fun openFolder(){chooseFolder("Map openen"){go(it)}}

 companion object { private val worker=Executors.newSingleThreadExecutor();private const val LABEL="system-label";private val listColumns=listOf("Naam" to 0,"Type" to 110,"Gewijzigd" to 120,"Grootte" to 80) }
 private val engine=Engine(context)
 private var all=listOf<JSONObject>()
 private val pendingCreates=mutableMapOf<String,JSONObject>()
 private var deferredOpen:String?=null
 private var deferredNotice:String?=null
 private fun waitToOpen(key:String){if(deferredOpen==key)return;deferredNotice?.let{EpocNotifications.completeProgress(context,it,app="System")};deferredOpen=key;val notice="system-open:"+java.util.UUID.randomUUID().toString();deferredNotice=notice;EpocNotifications.progress(context,notice,UiStyle.label("Waiting for the item to be saved…","Wachten tot het item is opgeslagen…"),app="System")}
 private fun finishDeferredOpen(key:String,success:Boolean){if(deferredOpen!=key)return;deferredOpen=null;deferredNotice?.let{EpocNotifications.completeProgress(context,it,app="System")};deferredNotice=null;if(success&&isAttachedToWindow&&isShown&&selectedKey==key)openSelected()}
 private val pendingRenames=mutableMapOf<String,Pair<String,String>>()
 private val pendingMoves=mutableMapOf<String,Pair<String,String>>()
 private val pendingDeletes=mutableMapOf<String,String>()
 private var visible=listOf<JSONObject>()
 private var folder=""
 private var showRecent=false
 private var selectedKey=""
 private var loading=false
 private var refreshQueued=false
 private var appsLoading=false
 // Leaving touch mode (a key after a touch-dismissed dialog, e.g. "Annuleren" in the delete dialog) makes
 // AbsListView resurrect its selection on the first visible item, which also overwrote selectedKey.
 // Keep the item the user had chosen instead (device QA round 2).
 // Window focus coming back from a dialog and focus re-entering the grid take the same resurrect/closest-child path.
 private val grid=object:GridView(context){
  private fun keep(block:()->Unit){
   val key=selectedKey;block()
   if(key.isEmpty()||isInTouchMode)return
   val index=visible.indexOfFirst{it.optString("key")==key};if(index<0)return
   selectedKey=key;if(selectedItemPosition!=index)setSelection(index);paintSelection()
  }
  override fun onTouchModeChanged(isInTouchMode:Boolean){keep{super.onTouchModeChanged(isInTouchMode)}}
  override fun onWindowFocusChanged(hasWindowFocus:Boolean){if(hasWindowFocus)keep{super.onWindowFocusChanged(true)} else super.onWindowFocusChanged(false)}
  override fun onFocusChanged(gainFocus:Boolean,direction:Int,previouslyFocusedRect:android.graphics.Rect?){if(gainFocus)keep{super.onFocusChanged(true,direction,previouslyFocusedRect)} else super.onFocusChanged(false,direction,previouslyFocusedRect)}
 }
 private val path=TextView(context)
 private val strip=FolderStrip(context)
 private val empty=TextView(context)
 private val icons=android.util.LruCache<String,Drawable>(24)
 private val pins=PinStore(context)
 private val viewPreferences=context.getSharedPreferences("system-view",0)
 private var listMode=viewPreferences.getBoolean("system.list",false)
 private val header=LinearLayout(context)
 private val viewToggle=TextView(context)
 private var typed=""
 private var lastTyped=0L
 private fun dp(n:Int)=(n*resources.displayMetrics.density+.5f).toInt()
 private val paper get()=UiStyle.current().paper
 private val ink get()=UiStyle.current().ink
 init {
  orientation=VERTICAL;isFocusable=true;isFocusableInTouchMode=true;setBackgroundColor(paper)
  val toolbar=LinearLayout(context).apply{tag=TOP_TOOLBAR;gravity=Gravity.CENTER_VERTICAL;setBackgroundColor(UiStyle.current().surface)}
  toolbar.addView(TextView(context).apply{Ui.bind(this,"↑");textSize=21f;gravity=Gravity.CENTER;descriptionUi("Bovenliggende map");tag=command("system.up");setTextColor(ink);setOnClickListener{val c=command("system.up");if(c.enabledNow?.invoke()!=false)c.action()}},LayoutParams(dp(36),dp(36)))
  toolbar.addView(viewToggle.apply{textSize=19f;gravity=Gravity.CENTER;tag=command("system.list-view");setTextColor(ink);setOnClickListener{toggleList()}},LayoutParams(dp(36),dp(36)))
  toolbar.addView(path.apply{tag=command("system.folder");textSize=13f;setTextColor(ink);gravity=Gravity.CENTER_VERTICAL;isSingleLine=true;ellipsize=android.text.TextUtils.TruncateAt.START;setOnClickListener{command("system.folder").action()}},LayoutParams(0,dp(36),1f))
  addView(toolbar,LayoutParams(-1,-2))
  val area=LinearLayout(context);area.addView(strip,LayoutParams(dp(25),-1))
  val frame=FrameLayout(context)
  grid.apply {
   numColumns=2;horizontalSpacing=dp(4);verticalSpacing=dp(2);stretchMode=GridView.STRETCH_COLUMN_WIDTH
   setPadding(dp(10),dp(6),dp(6),dp(6));clipToPadding=false;choiceMode=AbsListView.CHOICE_MODE_SINGLE
   selector=android.graphics.drawable.ColorDrawable(Color.TRANSPARENT)
   descriptionUi("System bestanden")
   adapter=FileAdapter()
   onItemClickListener=AdapterView.OnItemClickListener{_,_,position,_->selectedKey=visible[position].getString("key");openSelected()}
   onItemSelectedListener=object:AdapterView.OnItemSelectedListener{
    override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){if(position in visible.indices){selectedKey=visible[position].getString("key");paintSelection()}}
    override fun onNothingSelected(parent:AdapterView<*>?){}
   }
   onItemLongClickListener=AdapterView.OnItemLongClickListener{_,_,position,_->selectedKey=visible[position].getString("key");paintSelection();itemMenu();true}
   setOnKeyListener{_,code,event->
    if(event.action!=KeyEvent.ACTION_DOWN||event.isCtrlPressed||event.isAltPressed||event.isMetaPressed)false
    else when(code){
     KeyEvent.KEYCODE_DEL,KeyEvent.KEYCODE_ESCAPE->{up();true}
     KeyEvent.KEYCODE_MENU->{itemMenu();true}
     KeyEvent.KEYCODE_FORWARD_DEL->{removeSelected();true}
     else->{val unicode=event.unicodeChar
      if(unicode>32&&unicode and KeyCharacterMap.COMBINING_ACCENT==0){val now=SystemClock.uptimeMillis();typed=if(now-lastTyped>1000)"" else typed;lastTyped=now;typed+=String(Character.toChars(unicode));val found=visible.indexOfFirst{it.getString("name").startsWith(typed,true)};if(found>=0)setSelection(found);true}else false}
    }
   }
  }
  val content=LinearLayout(context).apply{orientation=VERTICAL};content.addView(header,LayoutParams(-1,dp(22)));content.addView(grid,LayoutParams(-1,0,1f))
  frame.addView(content,FrameLayout.LayoutParams(-1,-1))
  frame.addView(empty.apply{Ui.bind(this,"Deze map is leeg");textSize=16f;setTextColor(ink);gravity=Gravity.CENTER;visibility=GONE},FrameLayout.LayoutParams(-1,-1))
  header.gravity=Gravity.CENTER_VERTICAL;header.setPadding(dp(10)+dp(3)+dp(28)+dp(8),0,dp(12),0)
  for((label,width)in listColumns)header.addView(TextView(context).apply{textUi(label);textSize=11f;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END;gravity=Gravity.CENTER_VERTICAL;if(width==0)setPadding(dp(5),0,0,0)},if(width==0)LayoutParams(0,-1,1f)else LayoutParams(dp(width),-1))
  applyViewMode()
  area.addView(ContentZoom(context,"System",frame),LayoutParams(0,-1,1f));addView(area,LayoutParams(-1,0,1f));Ui.watch(this,"system-locale"){(grid.adapter as? BaseAdapter)?.notifyDataSetChanged()};UiStyle.watch(this,"system-theme"){setBackgroundColor(paper);toolbar.setBackgroundColor(UiStyle.current().surface);path.setTextColor(ink);empty.setTextColor(ink);(toolbar.getChildAt(0) as TextView).setTextColor(ink);viewToggle.setTextColor(ink);applyViewMode();(grid.adapter as BaseAdapter).notifyDataSetChanged();paintSelection();strip.invalidate();grid.invalidate()}
 }
 fun toggleList(){listMode=!listMode;viewPreferences.edit().putBoolean("system.list",listMode).apply();applyViewMode();(grid.adapter as BaseAdapter).notifyDataSetChanged();val index=visible.indexOfFirst{it.optString("key")==selectedKey};if(index>=0)grid.setSelection(index);grid.requestFocus();post{paintSelection()}}
 /** Grid: two columns of large icons. List: one 40dp row per item with Name · Type · Modified · Size columns under a sticky header. */
 private fun applyViewMode(){
  grid.numColumns=if(listMode)1 else 2;grid.verticalSpacing=if(listMode)0 else dp(2)
  viewToggle.text=if(listMode)"▦" else "☰";viewToggle.descriptionUi(if(listMode)"Rasterweergave" else "Lijstweergave")
  header.visibility=if(listMode)VISIBLE else GONE;header.setBackgroundColor(paper);for(n in 0 until header.childCount)(header.getChildAt(n) as TextView).setTextColor(UiStyle.current().muted)
 }
 private fun typeLabel(item:JSONObject):String=Ui.text(when(item.optString("kind")){"folder"->"Map";"app"->"App";"launch"->"Android-app";"pin"->item.optJSONObject("pin")?.let{p->when(p.optString("kind")){"ssh"->"SSH-host";"launch"->"Android-app";"document"->p.optString("app");else->"App"}}?:"App";"document"->when(item.optJSONObject("document")?.optString("kind")){"sheet"->"Sheet";"agenda"->"Agenda";else->"Word"};else->item.optString("kind")})
 /** Shows `modified` (epoch millis or ISO instant) when the core provides it; the core currently does not, so "—". */
 private fun modifiedLabel(item:JSONObject):String{val raw=item.opt("modified")?.takeIf{it!=JSONObject.NULL}?:item.optJSONObject("document")?.opt("modified")?.takeIf{it!=JSONObject.NULL};val ms=when(raw){is Number->raw.toLong();null->null;else->try{java.time.Instant.parse(raw.toString()).toEpochMilli()}catch(_:Exception){null}};return SystemModified.label(ms,System.currentTimeMillis(),java.time.ZoneId.systemDefault(),Ui.locale())}
 private fun sizeLabel(item:JSONObject):String=when(item.optString("kind")){
  "folder"->Ui.format("%1\$d items",all.count{it.optString("parent")==item.optString("key")})
  "document"->item.getJSONObject("document").opt("body")?.takeIf{it!=JSONObject.NULL}?.toString()?.toByteArray()?.size?.let{bytes->if(bytes<1024)"$bytes B" else String.format(Ui.locale(),"%.1f kB",bytes/1024f)}?:"—"
  else->"—"
 }
 /** PinStore items (dock-item shape, e.g. kind "ssh") shown in the root folder. */
 private fun pinItems():List<JSONObject> = pins.items().map{JSONObject().put("key","pin:${it.id}").put("kind","pin").put("name",it.label).put("parent","").put("pin",it.json())}
 private fun pinOf(item:JSONObject)=item.optJSONObject("pin")?.let{DockItem.read(it)}
 override fun dispatchKeyEvent(event:KeyEvent):Boolean{
  if(event.action==KeyEvent.ACTION_DOWN&&!event.isCtrlPressed&&!event.isAltPressed&&!event.isMetaPressed){
   if(event.keyCode in listOf(KeyEvent.KEYCODE_DPAD_LEFT,KeyEvent.KEYCODE_DPAD_RIGHT,KeyEvent.KEYCODE_DPAD_UP,KeyEvent.KEYCODE_DPAD_DOWN)){
    if(visible.isNotEmpty()){val from=visible.indexOfFirst{it.optString("key")==selectedKey}.coerceAtLeast(0);val delta=when(event.keyCode){KeyEvent.KEYCODE_DPAD_LEFT->-1;KeyEvent.KEYCODE_DPAD_RIGHT->1;KeyEvent.KEYCODE_DPAD_UP->-grid.numColumns;else->grid.numColumns};val next=(from+delta).coerceIn(0,visible.lastIndex);selectedKey=visible[next].getString("key");grid.requestFocus();grid.setSelection(next);paintSelection()};return true
   }
   when(event.keyCode){KeyEvent.KEYCODE_DEL,KeyEvent.KEYCODE_ESCAPE->{up();return true};KeyEvent.KEYCODE_FORWARD_DEL->{removeSelected();return true}}
  }
  return super.dispatchKeyEvent(event)
 }
 override fun onAttachedToWindow(){super.onAttachedToWindow();refresh()}
 fun refresh(){if(loading){refreshQueued=true;return};loading=true;engine.call(JSONObject().put("op","system_list"),{value->loading=false;if(refreshQueued){refreshQueued=false;refresh();return@call};val array=value as JSONArray;all=(0 until array.length()).map{array.getJSONObject(it)}.filter{it.optString("key") !in pendingDeletes}.map{item->val key=item.optString("key");pendingCreates[key]?.let{return@map JSONObject(it.toString())};JSONObject(item.toString()).apply{pendingRenames[key]?.let{put("name",it.second)};pendingMoves[key]?.let{put("parent",it.second)}}};all=all+pendingCreates.filterKeys{key->all.none{it.optString("key")==key}}.values;if(folder.isNotEmpty()&&all.none{it.optString("key")==folder})folder="";render()},{loading=false;if(refreshQueued){refreshQueued=false;refresh()}else host.error(it)})}
 private fun call(r:JSONObject,done:()->Unit={refresh()}){engine.call(r,{done()},{host.error(it)})}
 private fun folderName(key:String)=all.firstOrNull{it.optString("key")==key}?.optString("name")?:Ui.text("Documenten")
 private fun folderPath(key:String):String {val parts=mutableListOf<String>();var next=key;val seen=mutableSetOf<String>();while(next.isNotEmpty()&&seen.add(next)){val item=all.firstOrNull{it.optString("key")==next}?:break;parts.add(item.optString("name"));next=item.optString("parent")};return (listOf(Ui.text("Documenten"))+parts.reversed()).joinToString(" › ")}
 private fun render(){
  visible=if(showRecent)all.filter{it.optString("kind")=="document"}.sortedByDescending{it.getJSONObject("document").getLong("id")}else (all.filter{it.optString("parent")==folder}+(if(folder.isEmpty())pinItems()else emptyList())).sortedWith(compareBy<JSONObject>({when(it.optString("kind")){"folder"->0;"app","pin"->1;else->2}},{it.optString("name").lowercase()}))
  path.textUi{if(showRecent)Ui.text("Recente bestanden") else folderPath(folder)}
  Ui.watch(strip,"folder-label"){strip.label=if(showRecent)Ui.text("Recent") else folderName(folder)}
  empty.visibility=if(visible.isEmpty())VISIBLE else GONE
  (grid.adapter as FileAdapter).notifyDataSetChanged()
  val selected=visible.indexOfFirst{it.optString("key")==selectedKey}.coerceAtLeast(0)
  selectedKey=visible.getOrNull(selected)?.optString("key")?:""
  grid.setSelection(selected);if(visible.isEmpty())requestFocus()else grid.requestFocus();paintSelection()
 }
 private fun paintSelection(){for(n in 0 until grid.childCount){val view=grid.getChildAt(n) as? LinearLayout?:continue;val item=visible.getOrNull(grid.firstVisiblePosition+n)?:continue;val label=view.findViewWithTag<TextView>(LABEL)?:continue;val selected=item.optString("key")==selectedKey;label.setBackgroundColor(if(selected)UiStyle.current().selection else Color.TRANSPARENT);label.setTextColor(if(selected)UiStyle.current().selectionInk else ink)}}
 private fun go(key:String){folder=key;showRecent=false;selectedKey="";render()}
 fun up(){if(showRecent){go("");return};if(folder.isNotEmpty()){val previous=folder;go(all.firstOrNull{it.optString("key")==folder}?.optString("parent")?:"");selectedKey=previous;val index=visible.indexOfFirst{it.optString("key")==previous};if(index>=0)grid.setSelection(index)}}
 fun recent(){showRecent=true;folder="";selectedKey="";refresh()}
 private fun selected()=visible.firstOrNull{it.optString("key")==selectedKey}
 fun openSelected(){val item=selected()?:return;if(item.optString("key") in pendingCreates){waitToOpen(item.getString("key"));return};when(item.optString("kind")){
  "folder"->go(item.getString("key"))
  "app"->host.activate(item.getString("target"))
  "pin"->pinOf(item)?.let{host.openItem(it)}?:host.error("Deze snelkoppeling is ongeldig. Verwijder hem en voeg hem opnieuw toe.")
  "document"->openDocument(item.getJSONObject("document"))
  "launch"->{val component=ComponentName.unflattenFromString(item.optString("target"));try{check(component!=null);host.activity.startActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).setComponent(component).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED))}catch(e:Exception){host.error("Deze Android-app is niet meer beschikbaar. Je kunt de snelkoppeling verwijderen en opnieuw toevoegen.")}}
 }}
 private fun nameDialog(title:String,initial:String="",save:(String)->Unit){
  val field=EditText(context).apply{setSingleLine(true);setText(initial);descriptionUi("Itemnaam");selectAll()}
  val dialog=EpocDialogBuilder(context).titleUi(title).setView(field).negativeUi("Annuleren",null).positiveUi("OK",null).createUi()
  dialog.setOnShowListener{dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener{val name=field.text.toString().trim();if(name.isEmpty()){field.errorUi("Vul een naam in")}else{dialog.dismiss();save(name)}}}
  dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);dialog.showUi();field.requestFocus()
 }
 fun newFolder(){nameDialog("Nieuwe map"){name->
  val destination=folder;val previous=selectedKey;showRecent=false;val key="item:${Engine.nextId()}";val item=JSONObject().put("key",key).put("parent",destination).put("kind","folder").put("name",name)
  pendingCreates[key]=item;all=all+item;selectedKey=key;render()
  engine.call(JSONObject(item.toString()).put("op","system_save"),{pendingCreates.remove(key);finishDeferredOpen(key,true);refresh()},{message->pendingCreates.remove(key);finishDeferredOpen(key,false);all=all.filter{it.optString("key")!=key};if(folder==destination&&selectedKey==key)selectedKey=previous;render();refresh();host.error(message)})
 }}
 fun newFile(){EpocDialogBuilder(context).titleUi("Nieuw bestand").itemsUi(arrayOf("Word-document","Sheet-werkblad")){_,type->nameDialog(if(type==0)"Nieuw Word-document" else "Nieuw Sheet-werkblad"){name->
  val kind=if(type==0)"word" else "sheet";val body=if(type==0)JSONObject().put("text","")else JSONObject().put("cells",JSONObject());val destination=folder;val previous=selectedKey;val temporary="pending:"+java.util.UUID.randomUUID().toString();val doc=JSONObject().put("id",0).put("kind",kind).put("title",name).put("body",body);val item=JSONObject().put("key",temporary).put("parent",destination).put("kind","document").put("name",name).put("document",doc)
  pendingCreates[temporary]=item;all=all+item;showRecent=false;selectedKey=temporary;render()
  engine.call(JSONObject().put("op","save").put("kind",kind).put("title",name).put("body",body),{value->
   val result=value as JSONObject;val id=result.getLong("id");val key="doc:$id";val created=JSONObject(item.toString()).put("key",key).put("name",result.optString("title",name)).put("document",JSONObject(doc.toString()).put("id",id).put("title",result.optString("title",name)))
   pendingCreates.remove(temporary);pendingCreates[key]=created;if(deferredOpen==temporary)deferredOpen=key;all=all.filter{it.optString("key")!=key}.map{if(it.optString("key")==temporary)created else it};if(selectedKey==temporary)selectedKey=key;render()
   engine.call(JSONObject().put("op","system_move").put("key",key).put("parent",destination),{pendingCreates.remove(key);finishDeferredOpen(key,true);refresh()},{message->pendingCreates.remove(key);finishDeferredOpen(key,false);all=all.filter{it.optString("key")!=key};render();refresh();host.error(UiStyle.label("Document created but could not be moved: $message","Document gemaakt maar verplaatsen mislukt: $message"))})
  },{message->pendingCreates.remove(temporary);finishDeferredOpen(temporary,false);all=all.filter{it.optString("key")!=temporary};if(folder==destination&&selectedKey==temporary)selectedKey=previous;render();refresh();host.error(message)})
 }}.negativeUi("Annuleren",null).showUi()}
 private fun chooseFolder(title:String,exclude:String="",titleArgs:Array<Any> = emptyArray(),choose:(String)->Unit){
  fun isInside(key:String):Boolean{var p=key;val seen=mutableSetOf<String>();while(p.isNotEmpty()&&seen.add(p)){if(p==exclude)return true;p=all.firstOrNull{it.optString("key")==p}?.optString("parent")?:""};return false}
  val candidates=listOf("")+all.filter{it.optString("kind")=="folder"&&it.optString("key") !in pendingCreates&&!isInside(it.getString("key"))}.map{it.getString("key")}.sortedBy{folderPath(it)}
  EpocDialogBuilder(context).titleUi(title,*titleArgs).itemsUi({candidates.map{folderPath(it)}.toTypedArray()}){_,n->choose(candidates[n])}.negativeUi("Annuleren",null).showUi()
 }
 fun pinSelected(){
  val item=selected()?:return;if(item.optString("key") in pendingCreates)return
  val pin=when(item.optString("kind")){
   "pin"->pinOf(item)
   "app"->DockItem.suite(item.getString("target"))
   "launch"->ComponentName.unflattenFromString(item.optString("target"))?.let{DockItem.android(item.getString("name"),it)}
   "document"->item.getJSONObject("document").let{doc->when(doc.optString("kind")){"word"->DockItem.document(doc.getLong("id"),doc.getString("title"),"Word");"sheet"->DockItem.document(doc.getLong("id"),doc.getString("title"),"Sheet");else->null}}
   else->null
  }
  if(pin==null)host.error(Ui.text("Kies een app of een Word/Sheet-document"))else host.pinToDock(pin)
 }
 fun moveSelected(){val item=selected()?.takeIf{it.optString("kind")!="pin"&&!itemBusy(it)}?:return;chooseFolder("Verplaats %1\$s",item.getString("key"),arrayOf(item.getString("name"))){parent->
  if(itemBusy(item))return@chooseFolder
  val key=item.getString("key");val op=java.util.UUID.randomUUID().toString();val original=JSONObject(item.toString());val origin=folder
  pendingMoves[key]=op to parent;all=all.map{if(it.optString("key")==key)JSONObject(it.toString()).put("parent",parent)else it};render();val fallbackSelection=selectedKey
  engine.call(JSONObject().put("op","system_move").put("key",key).put("parent",parent),{if(pendingMoves[key]?.first==op){pendingMoves.remove(key);refresh()}},{message->if(pendingMoves[key]?.first==op){pendingMoves.remove(key);all=all.map{if(it.optString("key")==key&&it.optString("parent")==parent)JSONObject(it.toString()).put("parent",original.optString("parent"))else it};if(folder==origin&&selectedKey==fallbackSelection)selectedKey=key;render();refresh()};host.error(message)})
 }}
 fun renameSelected(){val item=selected()?:return;if(itemBusy(item))return
  if(item.optString("kind")=="document"){val doc=item.getJSONObject("document");if(doc.optString("kind") !in listOf("word","sheet")){host.error("Deze agenda heeft een vaste naam.");return}
   val key=item.getString("key");if(key in pendingRenames)return
   nameDialog("Naam wijzigen",doc.getString("title")){name->
    if(itemBusy(item))return@nameDialog
    val operation=java.util.UUID.randomUUID().toString();val original=item.optString("name");pendingRenames[key]=operation to name
    all=all.map{if(it.optString("key")==key)JSONObject(it.toString()).put("name",name)else it};render()
    engine.call(JSONObject().put("op","document_rename").put("id",doc.getLong("id")).put("title",name).put("expectedTitle",doc.getString("title")),{value->
     host.documentRenamed(doc.getLong("id"),(value as JSONObject).getString("title"));if(pendingRenames[key]?.first==operation){pendingRenames.remove(key);refresh()}
    },{message->if(pendingRenames[key]?.first==operation){pendingRenames.remove(key);all=all.map{if(it.optString("key")==key&&it.optString("name")==name)JSONObject(it.toString()).put("name",original)else it};render();refresh()};host.error(message)})
   };return}
  if(item.optString("kind") !in listOf("folder","launch"))return
  nameDialog("Naam wijzigen",item.getString("name")){name->
   if(itemBusy(item))return@nameDialog
   val key=item.getString("key");val operation=java.util.UUID.randomUUID().toString();val original=JSONObject(item.toString())
   pendingRenames[key]=operation to name;all=all.map{if(it.optString("key")==key)JSONObject(it.toString()).put("name",name)else it};render()
   engine.call(JSONObject(original.toString()).put("op","system_save").put("name",name),{
    if(pendingRenames[key]?.first==operation){pendingRenames.remove(key);refresh()}
   },{message->
    if(pendingRenames[key]?.first==operation){pendingRenames.remove(key);all=all.map{if(it.optString("key")==key&&it.optString("name")==name)JSONObject(it.toString()).put("name",original.optString("name")) else it};render();refresh()};host.error(message)
   })
  }
 }
 fun removeSelected(){val item=selected()?:return;if(itemBusy(item))return
  val label=item.getString("name");val kind=item.optString("kind")
  val message=when(kind){"document"->"Het document en de inhoud worden definitief verwijderd.";"folder"->"Alleen een lege map kan worden verwijderd.";else->"Alleen de snelkoppeling wordt verwijderd. De app blijft beschikbaar."}
  EpocDialogBuilder(context).titleUi("%1\$s verwijderen?",label).messageUi(message).negativeUi("Annuleren",null).positiveUi("Verwijderen"){_,_->
   if(itemBusy(item))return@positiveUi
   if(kind=="pin"){pins.remove(item.getJSONObject("pin").getString("id"));selectedKey="";render();return@positiveUi}
   val key=item.getString("key");val op=java.util.UUID.randomUUID().toString();val origin=folder;val original=JSONObject(item.toString());pendingDeletes[key]=op;all=all.filter{it.optString("key")!=key};selectedKey="";render();val fallbackSelection=selectedKey
   engine.call(JSONObject().put("op","system_delete").put("key",key),{if(pendingDeletes[key]==op){pendingDeletes.remove(key);if(kind=="document")host.forgetDocument(item.getJSONObject("document").getLong("id"));refresh()}},{failure->if(pendingDeletes[key]==op){pendingDeletes.remove(key);if(all.none{it.optString("key")==key})all=all+original;if(folder==origin&&selectedKey==fallbackSelection)selectedKey=key;render();refresh()};host.error(failure)})
  }.showUi()
 }
 private fun itemMenu(){val item=selected()?:return;val labels=mutableListOf("Openen");val actions=mutableListOf<()->Unit>({openSelected()});if(item.optString("kind")!="pin"){labels+="Verplaatsen naar…";actions+={moveSelected()}};if(item.optString("kind") in listOf("folder","launch") || item.optJSONObject("document")?.optString("kind") in listOf("word","sheet")){labels+="Naam wijzigen…";actions+={renameSelected()}};if(item.optString("kind")!="folder"){labels+=Ui.text("Aan app-balk toevoegen");actions+={pinSelected()}};labels+="Verwijderen…";actions+={removeSelected()};EpocDialogBuilder(context).setTitle(item.getString("name")).itemsUi(labels.toTypedArray()){_,n->actions[n]()}.showUi()}
 /** Apps the core stores as System items; other registered apps (e.g. SSH) become root pins. */
 private val coreApps=listOf("Word","Sheet","Agenda","Chat","Email")
 fun addSuiteApp(){val names=host.appNames().filter{it!="System"}.ifEmpty{coreApps}.sortedBy{coreApps.indexOf(it).let{i->if(i<0)coreApps.size else i}}.toTypedArray();EpocDialogBuilder(context).titleUi("App-snelkoppeling toevoegen").setItems(names){_,n->val name=names[n];showRecent=false
  if(name in coreApps){selectedKey="app:$name";call(JSONObject().put("op","system_restore_app").put("key","app:$name").put("target",name).put("parent",folder))}
  else{val pin=DockItem.suite(name);pins.add(pin);folder="";selectedKey="pin:${pin.id}";refresh()}
 }.negativeUi("Annuleren",null).showUi()}
 fun addAndroidApp(){
  val pm=context.packageManager
  if(appsLoading)return;appsLoading=true
  worker.execute {
   try{
    val targets=pm.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),0).filter{it.activityInfo.packageName!=context.packageName}.map{it to it.loadLabel(pm).toString()}.sortedBy{it.second.lowercase()}
    Handler(Looper.getMainLooper()).post {
     appsLoading=false;if(!host.activity.isFinishing){
      val panel=LinearLayout(context).apply{orientation=VERTICAL}
      val search=EditText(context).apply{hintUi("Zoek een Android-app");setSingleLine(true);descriptionUi("Android-app zoeken")}
      val list=ListView(context);var filtered=targets
      val labels=ArrayAdapter<String>(context,android.R.layout.simple_list_item_1,filtered.map{it.second})
      list.adapter=labels;panel.addView(search);panel.addView(list,LayoutParams(-1,dp(230)))
      val dialog=EpocDialogBuilder(context).titleUi("Android-app toevoegen").setView(panel).negativeUi("Annuleren",null).createUi()
      search.addTextChangedListener(object:TextWatcher{override fun beforeTextChanged(s:CharSequence?,st:Int,c:Int,af:Int){};override fun afterTextChanged(s:Editable?){};override fun onTextChanged(s:CharSequence?,st:Int,b:Int,c:Int){filtered=targets.filter{it.second.contains(s.toString(),true)};labels.clear();labels.addAll(filtered.map{it.second});labels.notifyDataSetChanged()}})
      list.onItemClickListener=AdapterView.OnItemClickListener{_,_,n,_->val(info,name)=filtered[n];val component=ComponentName(info.activityInfo.packageName,info.activityInfo.name);dialog.dismiss();showRecent=false;val key="item:${Engine.nextId()}";selectedKey=key;call(JSONObject().put("op","system_save").put("key",key).put("parent",folder).put("kind","launch").put("name",name).put("target",component.flattenToString()))}
      dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN);dialog.showUi()
     }
    }
   }catch(e:Exception){Handler(Looper.getMainLooper()).post{appsLoading=false;host.error(e.message?:"Apps konden niet worden geladen")}}
  }
 }
 private inner class FileAdapter:BaseAdapter(){
  override fun getCount()=visible.size
  override fun getItem(position:Int)=visible[position]
  override fun getItemId(position:Int)=position.toLong()
  override fun getView(position:Int,convert:View?,parent:ViewGroup):View {
   val item=visible[position];val selected=item.optString("key")==selectedKey
   val row=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL;setPadding(dp(3),dp(if(listMode)1 else 3),dp(6),dp(if(listMode)1 else 3));layoutParams=AbsListView.LayoutParams(-1,dp(if(listMode)40 else 84));descriptionUi("System-item: %1\$s",item.getString("name"))}
   val label=TextView(context).apply{tag=LABEL;text=item.getString("name");setPadding(dp(5),dp(2),dp(5),dp(2));setBackgroundColor(if(selected)UiStyle.current().selection else Color.TRANSPARENT);setTextColor(if(selected)UiStyle.current().selectionInk else ink)}
   if(!listMode){row.addView(icon(item,false),LayoutParams(dp(76),dp(67)));row.addView(label.apply{textSize=18f;maxLines=2;ellipsize=TextUtils.TruncateAt.END},LayoutParams(-2,-2));return row}
   row.addView(icon(item,true),LayoutParams(dp(28),dp(28)).apply{marginEnd=dp(8)})
   row.addView(FrameLayout(context).apply{addView(label.apply{textSize=15f;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END},FrameLayout.LayoutParams(-2,-2,Gravity.CENTER_VERTICAL))},LayoutParams(0,-1,1f))
   for((text,width)in listOf(typeLabel(item) to 110,modifiedLabel(item) to 120,sizeLabel(item) to 80))row.addView(TextView(context).apply{this.text=text;textSize=13f;isSingleLine=true;ellipsize=TextUtils.TruncateAt.END;setTextColor(UiStyle.current().muted);gravity=Gravity.CENTER_VERTICAL},LayoutParams(dp(width),-1))
   return row
  }
  /** App-style icon; launchers use the Android icon, pinned SSH hosts get a small host badge. */
  private fun icon(item:JSONObject,small:Boolean):View{
   val kind=item.optString("kind");val pin=if(kind=="pin")pinOf(item)else null
   val launchTarget=if(kind=="launch")item.optString("target")else if(pin?.kind=="launch")pin.target else null
   if(launchTarget!=null)return ImageView(context).apply{scaleType=ImageView.ScaleType.FIT_CENTER;val pad=dp(if(small)2 else 7);setPadding(pad,pad,pad,pad);var image=icons.get(launchTarget);if(image==null){image=try{context.packageManager.getActivityIcon(ComponentName.unflattenFromString(launchTarget)!!)}catch(e:Exception){context.packageManager.defaultActivityIcon};icons.put(launchTarget,image)};setImageDrawable(image)}
   val app=when(kind){"folder"->"System";"app"->item.getString("target");"pin"->pin?.let{it.app.ifBlank{it.target}}?:"System";else->when(item.getJSONObject("document").optString("kind")){"sheet"->"Sheet";"agenda"->"Agenda";else->"Word"}}
   val base=EpocAppIcon(context,app)
   if(pin?.kind!="ssh")return base
   return hostBadge(context,base,small)
  }
 }
}
private class FolderStrip(context:android.content.Context):View(context){
 var label="Documenten";set(value){field=value;invalidate()}
 init{UiStyle.watch(this,"folder-theme"){invalidate()}}
 override fun onDraw(canvas:Canvas){super.onDraw(canvas);canvas.drawColor(EpocTheme().ink);val p=Paint(Paint.ANTI_ALIAS_FLAG).apply{color=EpocTheme().paper;textSize=15*resources.displayMetrics.scaledDensity;textAlign=Paint.Align.CENTER};canvas.save();canvas.rotate(-90f,width/2f,height/2f);canvas.drawText(label,width/2f,height/2f+p.textSize*.35f,p);canvas.restore()}
}
/** "Gewijzigd" column: HH:mm for today, else "d MMM", "—" when unknown (system_list "modified", epoch ms). */
internal object SystemModified {
 fun label(ms:Long?,now:Long,zone:java.time.ZoneId,locale:java.util.Locale):String{
  if(ms==null||ms<=0)return "—"
  val at=java.time.Instant.ofEpochMilli(ms).atZone(zone)
  val today=java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
  return java.time.format.DateTimeFormatter.ofPattern(if(at.toLocalDate()==today)"HH:mm" else "d MMM",locale).format(at)
 }
}
