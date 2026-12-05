package nl.tader.system
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.*
import android.text.Spanned
import android.text.style.*
import android.view.*
import android.widget.*
import nl.tader.toolkit.*
import nl.tader.bridge.Engine
import org.json.*
import org.junit.*
import org.junit.Assert.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
@Implements(value=Engine::class,isInAndroidSdk=false)
class SystemUiEngineShadow {
 companion object {val calls=mutableListOf<String>();var holdList=false;val pendingLists=mutableListOf<(Any?)->Unit>();var deleteFailure:((String)->Unit)?=null;var holdDelete=false;var renameFailure:((String)->Unit)?=null;var holdRename=false;var folderFailure:((String)->Unit)?=null;var holdFolder=false;var holdDocSave=false;var docSaveDone:((Any?)->Unit)?=null;var docSaveFailure:((String)->Unit)?=null;var holdMove=false;var moveFailure:((String)->Unit)?=null;var moveDone:((Any?)->Unit)?=null}
 @Implementation fun call(request:JSONObject,done:(Any?)->Unit,fail:(String)->Unit){
  val op=request.optString("op");calls+=op
  val value:Any=when(op){
   "system_list"->JSONArray().put(JSONObject().put("key","folder:test").put("kind","folder").put("name","User folder").put("parent",""))
   "office_agenda_sets"->JSONArray()
   "office_calendar_view"->JSONObject().put("documentId",1).put("entries",JSONArray().put(JSONObject().put("id","event").put("title","User event").put("date",java.time.LocalDate.now().toString()).put("time","09:00"))).put("sources",JSONArray()).put("commands",JSONArray())
   "save"->JSONObject().put("id",request.optLong("id",1)).put("title",request.optString("title"))
   else->JSONObject()
  }
  if(op=="system_list"&&holdList){pendingLists.add(done);return}
  if(op=="system_delete"&&holdDelete){deleteFailure=fail;return}
  if(op=="document_rename"&&holdRename){renameFailure=fail;return}
  if(op=="system_save"&&holdFolder){folderFailure=fail;return}
  if(op=="save"&&holdDocSave){docSaveDone=done;docSaveFailure=fail;return}
  if(op=="system_move"&&holdMove){moveFailure=fail;moveDone=done;return}
  Handler(Looper.getMainLooper()).post{done(value)}
 }
}
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[27],shadows=[SystemUiEngineShadow::class],instrumentedPackages=["nl.tader.bridge"])
class SystemNativeUiTest {
 private lateinit var activity:EpocActivity
 private lateinit var host:Host
 private class Host(override val activity:EpocActivity):EpocHost {var actions=listOf<EpocCommand>();override fun commands(items:List<EpocCommand>){actions=items};override fun open(app:EpocApp){};override fun activate(name:String){};override fun forgetDocument(id:Long){};override fun commandMenu(){};var opened=mutableListOf<DockItem>();override fun openItem(item:DockItem){opened+=item}}
 private fun all(v:View):List<View> = listOf(v)+(if(v is ViewGroup)(0 until v.childCount).flatMap{all(v.getChildAt(it))}else emptyList())
 private fun idle()=Shadows.shadowOf(Looper.getMainLooper()).idle()
 private fun get(target:Any,name:String):Any?=target.javaClass.getDeclaredField(name).apply{isAccessible=true}.get(target)
 private fun command(id:String)=host.actions.single{it.id==id}
 @Before fun setup(){activity=Robolectric.buildActivity(EpocActivity::class.java).setup().visible().get();host=Host(activity);Ui.setLanguage(activity,"nl");UiStyle.set(activity,"light");SystemUiEngineShadow.calls.clear();SystemUiEngineShadow.pendingLists.clear();SystemUiEngineShadow.holdList=false;SystemUiEngineShadow.holdDelete=false;SystemUiEngineShadow.deleteFailure=null;SystemUiEngineShadow.holdRename=false;SystemUiEngineShadow.renameFailure=null;SystemUiEngineShadow.holdFolder=false;SystemUiEngineShadow.folderFailure=null;SystemUiEngineShadow.holdDocSave=false;SystemUiEngineShadow.docSaveDone=null;SystemUiEngineShadow.docSaveFailure=null;SystemUiEngineShadow.holdMove=false;SystemUiEngineShadow.moveFailure=null;SystemUiEngineShadow.moveDone=null;activity.getSharedPreferences("system-view",0).edit().clear().commit();activity.getSharedPreferences("system-pins",0).edit().clear().commit()}
 @After fun finish(){PopupRegistry.active().reversed().forEach{it.dismiss()};activity.finish();idle();UiStyle.set(activity,"light")}
 @Test fun rightActionsAndPathChooserAreRegisteredWithNewGrouping(){
  val root=SystemApp{}.create(host)
  for(id in listOf("system.settings","system.recent","system.new-file","system.new-folder","system.store"))assertSame(command(id),(root as EpocShell).railCommands.single{it.id==id})
  for(id in listOf("system.new-file","system.new-folder","system.android","system.suite")){assertEquals("Bestand",command(id).group);assertEquals(listOf("Nieuw"),command(id).menuPath)}
  assertEquals("Extra",command("system.store").group);assertEquals("Extra",command("system.settings").group);assertTrue(all(root).any{it.tag===command("system.folder")})
  assertFalse(command("system.up").enabledNow!!());assertFalse(command("system.delete").enabledNow!!())
 }
 @Test fun refreshDuringAnInflightReadDoesNotReplaceNewerViewWithStaleData(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"};val refresh=files.javaClass.getDeclaredMethod("refresh").apply{isAccessible=true}
  SystemUiEngineShadow.holdList=true;refresh.invoke(files);refresh.invoke(files);assertEquals(1,SystemUiEngineShadow.pendingLists.size)
  val stale=JSONArray().put(JSONObject().put("key","folder:test").put("kind","folder").put("name","Old name").put("parent",""));SystemUiEngineShadow.pendingLists.removeAt(0).invoke(stale)
  assertEquals("A newer read is started",1,SystemUiEngineShadow.pendingLists.size)
  @Suppress("UNCHECKED_CAST") val before=get(files,"all") as List<JSONObject>;assertEquals("User folder",before.single().getString("name"))
  val fresh=JSONArray().put(JSONObject().put("key","folder:test").put("kind","folder").put("name","New name").put("parent",""));SystemUiEngineShadow.pendingLists.removeAt(0).invoke(fresh)
  @Suppress("UNCHECKED_CAST") val after=get(files,"all") as List<JSONObject>;assertEquals("New name",after.single().getString("name"));SystemUiEngineShadow.holdList=false
 }
 @Test fun failedDeletionRestoresItemAfterImmediateRemoval(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"};SystemUiEngineShadow.holdDelete=true;files.javaClass.getDeclaredField("selectedKey").apply{isAccessible=true}.set(files,"folder:test")
  command("system.delete").action();idle();val dialog=PopupRegistry.active().last() as android.app.AlertDialog;dialog.getButton(-1).performClick();idle()
  @Suppress("UNCHECKED_CAST") val removed=get(files,"all") as List<JSONObject>;assertTrue("item not removed; calls="+SystemUiEngineShadow.calls,removed.none{it.optString("key")=="folder:test"});assertNotNull("delete not invoked",SystemUiEngineShadow.deleteFailure)
  SystemUiEngineShadow.deleteFailure!!("fixture error");idle()
  @Suppress("UNCHECKED_CAST") val restored=get(files,"all") as List<JSONObject>;assertTrue(restored.any{it.optString("key")=="folder:test"})
 }
 @Test fun newFolderAppearsImmediatelySurvivesRefreshAndDisappearsWhenSaveFails(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"};SystemUiEngineShadow.holdFolder=true
  command("system.new-folder").action();idle();val dialog=PopupRegistry.active().last() as android.app.AlertDialog;all(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("New folder");dialog.getButton(-1).performClick()
  @Suppress("UNCHECKED_CAST") fun rows()=get(files,"all") as List<JSONObject>
  val created=rows().single{it.optString("name")=="New folder"};assertEquals("folder",created.getString("kind"));assertNotNull(SystemUiEngineShadow.folderFailure);assertTrue(command("system.open").enabledNow!!.invoke())
  files.javaClass.getDeclaredMethod("refresh").apply{isAccessible=true}.invoke(files);idle();assertTrue("Pending folder must survive stale refresh",rows().any{it.optString("name")=="New folder"})
  SystemUiEngineShadow.folderFailure!!("fixture error");idle();assertTrue(rows().none{it.optString("name")=="New folder"})
 }
 @Test fun newDocumentAppearsImmediatelyAndIsRemovedIfItsSaveFails(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"};SystemUiEngineShadow.holdDocSave=true
  command("system.new-file").action();idle();val choose=PopupRegistry.active().last() as android.app.AlertDialog;choose.listView.performItemClick(null,0,0);idle();val dialog=PopupRegistry.active().last() as android.app.AlertDialog;all(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("Pending document");dialog.getButton(-1).performClick()
  @Suppress("UNCHECKED_CAST") fun rows()=get(files,"all") as List<JSONObject>
  val item=rows().single{it.optString("name")=="Pending document"};assertEquals("document",item.getString("kind"));assertTrue(command("system.open").enabledNow!!.invoke());assertFalse(command("dock.pin").enabledNow!!.invoke());assertNotNull(SystemUiEngineShadow.docSaveFailure)
  files.javaClass.getDeclaredMethod("refresh").apply{isAccessible=true}.invoke(files);idle();assertTrue(rows().any{it.optString("name")=="Pending document"});SystemUiEngineShadow.docSaveFailure!!("fixture error");idle();assertTrue(rows().none{it.optString("name")=="Pending document"})
 }
 @Test fun failedMoveAfterDocumentCreationRemovesTemporaryDestinationAndRefreshes(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"};files.javaClass.getDeclaredMethod("go",String::class.java).apply{isAccessible=true}.invoke(files,"folder:test");SystemUiEngineShadow.holdDocSave=true;SystemUiEngineShadow.holdMove=true
  command("system.new-file").action();idle();(PopupRegistry.active().last() as android.app.AlertDialog).listView.performItemClick(null,1,1);idle();val dialog=PopupRegistry.active().last() as android.app.AlertDialog;all(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("Created sheet");dialog.getButton(-1).performClick()
  @Suppress("UNCHECKED_CAST") fun rows()=get(files,"all") as List<JSONObject>
  assertEquals("folder:test",rows().single{it.optString("name")=="Created sheet"}.getString("parent"));SystemUiEngineShadow.docSaveDone!!(JSONObject().put("id",42).put("title","Created sheet"));assertNotNull(SystemUiEngineShadow.moveFailure);assertEquals("doc:42",rows().single{it.optString("name")=="Created sheet"}.getString("key"))
  SystemUiEngineShadow.holdList=true;SystemUiEngineShadow.moveFailure!!("fixture error");assertTrue(rows().none{it.optString("name")=="Created sheet"});assertTrue("Reload the actual location after partial failure",SystemUiEngineShadow.pendingLists.isNotEmpty());SystemUiEngineShadow.holdList=false
 }
 @Test fun openingPendingDocumentWaitsForSaveAndMoveWithoutLosingTheRequest(){
  val opened=mutableListOf<JSONObject>();val root=SystemApp{opened.add(it)}.create(host);activity.setContentView(root);idle();SystemUiEngineShadow.holdDocSave=true;SystemUiEngineShadow.holdMove=true
  command("system.new-file").action();idle();(PopupRegistry.active().last() as android.app.AlertDialog).listView.performItemClick(null,0,0);idle();val dialog=PopupRegistry.active().last() as android.app.AlertDialog;all(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("Open when ready");dialog.getButton(-1).performClick()
  command("system.open").action();assertTrue(opened.isEmpty());EpocNotifications.toggle(activity);assertTrue(all(activity.window.decorView).any{it is ProgressBar});EpocNotifications.toggle(activity)
  SystemUiEngineShadow.docSaveDone!!(JSONObject().put("id",42).put("title","Open when ready"));assertTrue(opened.isEmpty());SystemUiEngineShadow.moveDone!!(true);assertEquals(42,opened.single().getLong("id"));assertEquals("Open when ready",opened.single().getString("title"))
 }
 @Test fun openingPendingDocumentDoesNotInterruptANewerSelection(){
  val opened=mutableListOf<JSONObject>();val root=SystemApp{opened.add(it)}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"};SystemUiEngineShadow.holdDocSave=true;SystemUiEngineShadow.holdMove=true
  command("system.new-file").action();idle();(PopupRegistry.active().last() as android.app.AlertDialog).listView.performItemClick(null,0,0);idle();val dialog=PopupRegistry.active().last() as android.app.AlertDialog;all(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("No interruption");dialog.getButton(-1).performClick();command("system.open").action()
  files.javaClass.getDeclaredField("selectedKey").apply{isAccessible=true}.set(files,"folder:test");SystemUiEngineShadow.docSaveDone!!(JSONObject().put("id",43).put("title","No interruption"));SystemUiEngineShadow.moveDone!!(true);assertTrue("Opening must not override a newer selection",opened.isEmpty())
 }
 @Test fun documentRenameIsImmediateAndRestoresOnFailure(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"}
  val doc=JSONObject().put("id",1).put("kind","word").put("title","Old title");val item=JSONObject().put("key","doc:1").put("kind","document").put("name","Old title").put("parent","").put("document",doc)
  files.javaClass.getDeclaredField("all").apply{isAccessible=true}.set(files,listOf(item));files.javaClass.getDeclaredField("selectedKey").apply{isAccessible=true}.set(files,"doc:1");files.javaClass.getDeclaredMethod("render").apply{isAccessible=true}.invoke(files)
  SystemUiEngineShadow.holdRename=true;command("system.rename").action();idle();val dialog=PopupRegistry.active().last() as android.app.AlertDialog;all(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("New title");dialog.getButton(-1).performClick()
  @Suppress("UNCHECKED_CAST") val changed=get(files,"all") as List<JSONObject>;assertEquals("New title",changed.single().getString("name"));assertNotNull(SystemUiEngineShadow.renameFailure);assertFalse(command("system.rename").enabledNow!!.invoke());assertFalse(command("system.move").enabledNow!!.invoke());assertFalse(command("system.delete").enabledNow!!.invoke())
  SystemUiEngineShadow.holdList=true;SystemUiEngineShadow.renameFailure!!("fixture error");@Suppress("UNCHECKED_CAST") val restored=get(files,"all") as List<JSONObject>;assertEquals("Old title",restored.single().getString("name"));assertTrue(command("system.rename").enabledNow!!.invoke());assertTrue(command("system.move").enabledNow!!.invoke());assertTrue(command("system.delete").enabledNow!!.invoke());SystemUiEngineShadow.holdList=false
 }
 @Test fun lateDeleteFailureKeepsTheUsersNewSelection(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"}
  val allField=files.javaClass.getDeclaredField("all").apply{isAccessible=true};val selected=files.javaClass.getDeclaredField("selectedKey").apply{isAccessible=true}
  fun folder(key:String)=JSONObject().put("key",key).put("kind","folder").put("name",key).put("parent","")
  allField.set(files,listOf(folder("folder:test"),folder("folder:two"),folder("folder:three")));selected.set(files,"folder:test");files.javaClass.getDeclaredMethod("render").apply{isAccessible=true}.invoke(files)
  SystemUiEngineShadow.holdDelete=true;command("system.delete").action();idle();(PopupRegistry.active().last() as android.app.AlertDialog).getButton(-1).performClick();idle();assertNotNull(SystemUiEngineShadow.deleteFailure)
  selected.set(files,"folder:two");SystemUiEngineShadow.holdList=true;SystemUiEngineShadow.deleteFailure!!("fixture error")
  assertEquals("folder:two",selected.get(files));SystemUiEngineShadow.holdList=false
 }
 @Test fun themeAndCachedStatusKeepFolderSelectionWithoutEngineReads(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"};val selected=get(files,"selectedKey");val folder=get(files,"folder");val before=SystemUiEngineShadow.calls.toList()
  assertTrue(command("system.delete").enabledNow!!());assertTrue(command("system.rename").enabledNow!!())
  for(style in listOf("light","dark")){UiStyle.set(activity,style);assertEquals(selected,get(files,"selectedKey"));assertEquals(folder,get(files,"folder"));assertEquals(UiStyle.current().paper,(files.background as ColorDrawable).color);(files as EpocStatusProvider).statusText();assertEquals(before,SystemUiEngineShadow.calls)}
 }
 @Test fun listViewTogglePersistsAndShowsColumnsWithLabelSelection(){
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"}
  val grid=all(root).filterIsInstance<GridView>().single();assertEquals(2,grid.numColumns);assertFalse(command("system.list-view").checkedNow!!())
  assertEquals(KeyEvent.KEYCODE_L,command("system.list-view").shortcutKey);assertTrue(command("system.list-view").shortcutShift);assertEquals("Beeld",command("system.list-view").group)
  command("system.list-view").action();idle();grid.measure(View.MeasureSpec.makeMeasureSpec(900,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY));grid.layout(0,0,900,400)
  assertEquals(1,grid.numColumns);assertTrue(command("system.list-view").checkedNow!!());assertTrue(activity.getSharedPreferences("system-view",0).getBoolean("system.list",false))
  assertTrue(all(root).filterIsInstance<TextView>().any{it.text.toString()=="Gewijzigd"&&(it.parent as View).visibility==View.VISIBLE})
  val row=grid.adapter.getView(0,null,grid);assertTrue(all(row).filterIsInstance<TextView>().any{it.text.toString()=="Map"});assertTrue(all(row).filterIsInstance<TextView>().any{it.text.toString()=="0 items"})
  val label=row.findViewWithTag<TextView>("system-label");assertEquals("User folder",label.text.toString());assertEquals(UiStyle.current().selection,(label.background as ColorDrawable).color)
  assertEquals(true,SystemApp{}.create(Host(activity)).let{view->get(all(view).first{it.javaClass.simpleName=="SystemFiles"},"listMode")})
  command("system.list-view").action();grid.measure(View.MeasureSpec.makeMeasureSpec(900,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(400,View.MeasureSpec.EXACTLY));grid.layout(0,0,900,400);assertEquals(2,grid.numColumns);assertEquals(files,all(root).first{it.javaClass.simpleName=="SystemFiles"})
 }
 @Test fun pinnedSshHostsShowInRootAndOpenThroughHost(){
  val item=DockItem.ssh("h1","Build box");PinStore(activity).add(item)
  val root=SystemApp{}.create(host);activity.setContentView(root);idle();val files=all(root).first{it.javaClass.simpleName=="SystemFiles"}
  @Suppress("UNCHECKED_CAST") val visible=get(files,"visible") as List<JSONObject>;val pin=visible.single{it.optString("kind")=="pin"};assertEquals("Build box",pin.getString("name"))
  files.javaClass.getDeclaredField("selectedKey").apply{isAccessible=true}.set(files,pin.getString("key"))
  assertFalse(command("system.move").enabledNow!!());assertTrue(command("dock.pin").enabledNow!!())
  command("system.open").action();assertEquals(listOf(item),host.opened)
  command("system.list-view").action();val grid=all(root).filterIsInstance<GridView>().single();val row=grid.adapter.getView(visible.indexOf(pin),null,grid)
  assertTrue(all(row).filterIsInstance<TextView>().any{it.text.toString()=="SSH-host"});assertTrue(all(row).any{it.contentDescription=="SSH-host"})
 }
}
