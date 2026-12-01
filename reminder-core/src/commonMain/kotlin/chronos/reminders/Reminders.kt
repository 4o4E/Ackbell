package chronos.reminders

import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable

@Serializable data class Device(val id:String,val name:String)
@Serializable data class Rule(val id:String,val title:String,val body:String,val at:Long,val interval:Long=0,val targets:Set<String>,val enabled:Boolean=true)
@Serializable data class Item(val ruleId:String,val at:Long,val title:String,val body:String,val targets:Set<String>,val read:Boolean=false,val generation:Long=0)
@Serializable data class Action(val id:String,val ruleId:String,val at:Long,val generation:Long,val read:Boolean)
@Serializable data class SyncRequest(val device:Device,val cursor:Long,val items:List<Item>,val actions:List<Action>)
@Serializable data class OccurrenceId(val ruleId:String,val at:Long)
@Serializable data class SyncReply(val cursor:Long,val configVersion:Long,val rules:List<Rule>?=null,val devices:List<Device>?=null,val items:List<Item>,val rejected:List<OccurrenceId> = emptyList())
@Serializable data class SaveRules(val version:Long,val rules:List<Rule>)
data class ClientView(val device:Device,val endpoint:String,val connected:Boolean,val version:Long,val rules:List<Rule>,val devices:List<Device>,val items:List<Item>,val error:String?=null)
interface ReminderControl {
    val view: StateFlow<ClientView>
    suspend fun configure(endpoint:String,token:String,name:String)
    suspend fun sync()
    suspend fun saveRules(version:Long,rules:List<Rule>)
    suspend fun mark(item:Item,read:Boolean)
}
fun validateRules(rules:List<Rule>) {
    require(rules.distinctBy { it.id }.size == rules.size) { "规则标识重复" }
    for (r in rules) {
        require(r.id.matches(Regex("[A-Za-z0-9_-]{1,128}")) && r.title.isNotBlank() && r.title.length <= 250 && r.body.length <= 8192) { "规则标识或内容无效" }
        require(r.at > 0 && (r.interval == 0L || r.interval >= 60_000L)) { "时间戳须为正数，重复间隔至少一分钟" }
        require(r.targets.isNotEmpty() && r.targets.all { it.isNotBlank() }) { "请选择接收设备" }
    }
}
fun nextAt(rule:Rule,afterExclusive:Long):Long? {
    if (!rule.enabled) return null
    if (afterExclusive < rule.at) return rule.at
    if (rule.interval <= 0) return null
    val add = rule.interval - (afterExclusive-rule.at) % rule.interval
    return if (afterExclusive > Long.MAX_VALUE-add) null else afterExclusive+add
}
fun occurrences(rule:Rule,afterExclusive:Long,untilInclusive:Long):Sequence<Long> =
    generateSequence(nextAt(rule,afterExclusive)) { nextAt(rule,it) }.takeWhile { it <= untilInclusive }
fun applyAction(item:Item,action:Action):Item =
    if (item.ruleId == action.ruleId && item.at == action.at && item.generation == action.generation && item.read != action.read)
        item.copy(read=action.read,generation=item.generation+1) else item
