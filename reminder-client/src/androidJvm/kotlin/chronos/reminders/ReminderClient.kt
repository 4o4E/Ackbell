package chronos.reminders

import androidx.room.Transactor
import androidx.room.useWriterConnection
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString

/** 同一设备只有一个客户端。网络调用不占用本地调度的锁，断网也能处理提醒。 */
class ReminderClient(private val db:ReminderDatabase,private val secrets:SecretStore,private val defaultName:String,
                     private val onChanged:()->Unit={},private val onPending:()->Unit={}) : ReminderControl {
    private val dao=db.dao(); private val local=Mutex(); private val network=Mutex()
    private val state=MutableStateFlow(ClientView(Device("", defaultName),"",false,0,emptyList(),emptyList(),emptyList()))
    override val view:StateFlow<ClientView> = state.asStateFlow()
    val alarmRemote = AlarmRemote(secrets::get, { local.withLock { dao.setting("shared-alarm-cache") } },
        { payload -> local.withLock { dao.set(Setting("shared-alarm-cache", payload)) } })
    suspend fun loadIdentity(): Device = local.withLock { identity() }
    private var showHistory=false
    private suspend fun <T> tx(f:suspend ()->T):T=db.useWriterConnection { it.withTransaction(Transactor.SQLiteTransactionType.IMMEDIATE) { f() } }
    private suspend inline fun <reified T> get(k:String,default:T):T=dao.setting(k)?.let { wire.decodeFromString<T>(it) } ?:default
    private suspend inline fun <reified T> put(k:String,v:T)=dao.set(Setting(k,wire.encodeToString(v)))
    private suspend fun identity():Device {
        val saved=dao.setting("device")
        if(saved!=null) return wire.decodeFromString(saved)
        return Device(UUID.randomUUID().toString(),defaultName).also { put("device",it) }
    }
    private fun CachedItem.value()=wire.decodeFromString<Item>(payload)
    private fun Item.row(upload:Boolean=false)=CachedItem(ruleId,at,wire.encodeToString(this),upload,!read)
    private suspend fun publish(error:String?=null) {
        if(!showHistory) return
        val c=secrets.get(); state.value=ClientView(identity(),c?.endpoint.orEmpty(),c!=null,get("version",0L),get("rules",emptyList()),get("devices",emptyList()),dao.history().map{it.value()},error)
    }
    suspend fun load()=local.withLock { showHistory=true; publish() }
    override suspend fun configure(endpoint:String,token:String,name:String) {
        val c=Connection(chronos.reminders.endpoint(endpoint),token.trim()); require(c.token.isNotBlank() && name.isNotBlank()) { "请输入令牌与设备名称" }
        network.withLock {
            val prev=secrets.get()
            require(prev==null || prev.endpoint==c.endpoint) { "为保护离线记录，当前设备已绑定其他服务地址" }
            val d=local.withLock { identity().copy(name=name.trim()) }
            val requestedAt=System.currentTimeMillis()
            val reply=wire.decodeFromString<SyncReply>(exchange(c,"POST","/api/sync",wire.encodeToString(SyncRequest(d,0,emptyList(),emptyList()))))
            local.withLock { secrets.set(c); tx { put("device",d); merge(reply,requestedAt) }; publish() }
        }
        tick(); onChanged(); onPending()
    }
    private suspend fun merge(reply:SyncReply,requestedAt:Long) {
        // The server returns history through its snapshot. Start local scheduling at the request,
        // not at epoch zero, so an old recurring rule cannot generate years of provisional rows.
        reply.rules?.let { validateRules(it); put("rules",it); put("tick",requestedAt) }
        reply.devices?.let { put("devices",it) }
        val pending=dao.pending().map { wire.decodeFromString<Action>(it.payload) }.groupBy { it.ruleId to it.at }
        for (server in reply.items) {
            val current=pending[server.ruleId to server.at].orEmpty().fold(server,::applyAction)
            dao.store(current.row())
        }
        for (missing in reply.rejected) dao.rejected(missing.ruleId,missing.at)
        put("cursor",reply.cursor); put("version",reply.configVersion)
    }
    private data class Batch(val request:SyncRequest,val sentSeq:Long?)
    override suspend fun sync() {
        val c=secrets.get()?:return
        network.withLock {
            try {
                do {
                    val batch=local.withLock {
                        val p=dao.pendingUpload(); Batch(SyncRequest(identity(),get("cursor",0L),dao.uploads().map{it.value().copy(read=false,generation=0)},p.map { wire.decodeFromString(it.payload) }),p.lastOrNull()?.seq)
                    }
                    val requestedAt=System.currentTimeMillis()
                    val reply=wire.decodeFromString<SyncReply>(exchange(c,"POST","/api/sync",wire.encodeToString(batch.request)))
                    local.withLock { tx { batch.sentSeq?.let { dao.sent(it) }; for(i in batch.request.items) dao.uploaded(i.ruleId,i.at); merge(reply,requestedAt) }; if(reply.items.isNotEmpty() || reply.rejected.isNotEmpty() || reply.devices!=null || reply.rules!=null || state.value.error!=null) publish() }
                } while(batch.request.items.size==16 || batch.request.actions.size==64)
            } catch(e:CancellationException) { throw e } catch(e:Exception) { local.withLock { if(showHistory) state.value=state.value.copy(error=e.message) }; throw e }
        }
        tick(); onChanged()
    }
    override suspend fun saveRules(version:Long,rules:List<Rule>) {
        validateRules(rules); val c=secrets.get()?:error("请先连接提醒服务")
        network.withLock { exchange(c,"PUT","/api/rules",wire.encodeToString(SaveRules(version,rules))) }; sync()
    }
    override suspend fun mark(item:Item,read:Boolean) {
        local.withLock { tx {
            val row=dao.item(item.ruleId,item.at) ?: error("找不到这条提醒"); val existing=row.value()
            if(existing.generation!=item.generation || existing.read==read) return@tx
            val a=Action(UUID.randomUUID().toString(),item.ruleId,item.at,item.generation,read)
            dao.enqueue(PendingChange(payload=wire.encodeToString(a))); dao.store(applyAction(existing,a).row(row.upload))
        }; publish() }; onChanged(); onPending()
    }
    suspend fun tick() {
        val changed=local.withLock { val now=System.currentTimeMillis(); val last=get("tick",0L); if(now<last) { put("tick",now); return@withLock false }
            val rules=get("rules",emptyList<Rule>()); if(rules.isEmpty()) return@withLock false
            var added=false
            val device=identity().id
            tx { for(r in rules) if(device in r.targets) for(at in occurrences(r,last,now)) {
                if(dao.create(Item(r.id,at,r.title,r.body,r.targets).row(true))!=-1L) added=true
            }; put("tick",now) }
            if(added) publish(); added
        }; if(changed) { onChanged(); onPending() }
    }
    suspend fun nextWake():Long?=local.withLock { val floor=get("tick",System.currentTimeMillis()); val device=identity().id; get("rules",emptyList<Rule>()).asSequence().filter { device in it.targets }.mapNotNull { nextAt(it,floor) }.minOrNull() }
    suspend fun visible():List<Item> = local.withLock { val who=identity().id; dao.unread().map { it.value() }.filter { who in it.targets } }
    suspend fun find(id:String,at:Long):Item?=local.withLock { dao.item(id,at)?.value() }
}
