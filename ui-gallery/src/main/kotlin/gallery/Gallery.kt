package gallery

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.*
import chronos.reminders.*
import chronos.reminders.ui.ReminderScreen
import kotlinx.coroutines.flow.MutableStateFlow
import gallery.resources.Res
import gallery.resources.arrow_forward
import gallery.resources.expand_more
import org.jetbrains.compose.resources.painterResource

private data class Story(val title:String,val scenario:String,val logic:String)
private val stories=listOf(
    Story("一天的安排","从早上起床到晚上睡觉，在同一页查看一条闹钟和四条通知。","点卡片展开或收起详情；右侧开关只控制这一项以后的触发，不改变历史已读状态。"),
    Story("日期调整","这周临时晚起，但午饭、午休、运动和睡觉的通知时间不变。","同一区间只选一种调整。推迟 10 分钟后首页起床时间变成 08:50；区间结束恢复 08:40。"),
    Story("提醒收件箱","回看一天的四条通知。比如先看运动提醒，运动结束再点已读。","打开详情不算已读；标记已读只处理这一次，取消已读仍是原记录。起床闹钟不进入收件箱。"),
    Story("提醒规则","分别决定午饭、午休结束、运动和睡觉的通知在哪些设备出现。","每条通知至少保留一台设备。改变一条的接收设备，不影响其他通知或已经发生的记录。"),
    Story("新建闹钟","新建 08:40 工作日起床闹钟，选「开电脑」，提前 5 分钟执行。","点钟面选时分；重复规则三选一。点铃声行修改，点静音键直接清除铃声。振动独立。"),
    Story("设置","首次连接 Ackbell，或检查已经配置的后端地址。","手机只填 Ackbell 地址、令牌、设备名称。HA 凭证只留在后端。这里的连接只改变展厅示例。"),
    Story("明天晚起","把明天 08:40 的闹钟推迟 10 分钟，观察已关联的开机安排。","切换在线与离线场景后保存。离线先改手机；后端收到同一版规则后替换旧时间。已同步不等于电脑已开机。")
)
private val baseline=Story("现版对照","对照已交付的提醒页，检查新设计是否遗漏连接、规则或历史操作。","这里运行现版组件，保留原来的 Material 3 样式。使用独立示例数据，不改变设计故事的状态。")
private val devices=listOf(Device("phone","手机"),Device("desk","工作电脑"))
private data class Plan(val id:String,val name:String,val time:String,val message:String)
private val wake=Plan("wake","起床","08:40","工作日按时响铃；只联动预先关联的家居任务。")
private val notices=listOf(
    Plan("lunch","午饭","11:59","午饭时间到了。"),
    Plan("break","午休结束","13:40","午休结束，准备开始下午的安排。"),
    Plan("exercise","运动","17:25","到运动时间了。"),
    Plan("sleep","睡觉","23:50","准备休息，早点睡。")
)
private val plans=listOf(wake)+notices
private val defaultTargets=devices.map { it.id }.toSet()
private fun targetNames(ids:Set<String>)=devices.filter { it.id in ids }.joinToString("、"){it.name}
private fun Plan.timestamp()=java.time.LocalDate.parse("2026-12-02").atTime(java.time.LocalTime.parse(time)).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
// Story fixtures live only in this process. No databases, network, notifications or HA calls.
private class Exhibit: ReminderControl {
    private val rules=notices.map { Rule(it.id,it.name,it.message,it.timestamp(),0,defaultTargets) }
    override val view=MutableStateFlow(ClientView(devices.first(),"https://example.invalid",true,1,rules,devices,rules.map{Item(it.id,it.at,it.title,it.body,it.targets)}))
    override suspend fun configure(endpoint:String,token:String,name:String){view.value=view.value.copy(endpoint=endpoint,connected=true,device=devices.first().copy(name=name))}
    override suspend fun sync(){view.value=view.value.copy(error=null)}
    override suspend fun saveRules(version:Long,rules:List<Rule>){validateRules(rules);require(version==view.value.version);view.value=view.value.copy(version=version+1,rules=rules)}
    override suspend fun mark(item:Item,read:Boolean){view.value=view.value.copy(items=view.value.items.map{if(it==item) applyAction(it,Action("demo",it.ruleId,it.at,it.generation,read)) else it})}
}
private val ink=Color(0xff1b3937); private val mist=Color(0xffedf3ed)
private val colors @Composable get()=MaterialTheme.colorScheme
@Composable private fun Label(s:String){Text(s,color=colors.primary,fontSize=12.sp,fontWeight=FontWeight.SemiBold,letterSpacing=1.sp)}
@Composable private fun Pill(s:String,selected:Boolean,click:()->Unit){
    Box(Modifier.clip(CircleShape).background(if(selected) colors.primary else colors.surfaceVariant).clickable(onClick=click).padding(horizontal=13.dp,vertical=7.dp)){
        Text(s,fontSize=13.sp,color=if(selected) colors.onPrimary else colors.onSurfaceVariant)
    }
}
@Composable private fun NavigationButton(label:String,back:Boolean=false,onClick:()->Unit){
    TextButton(onClick=onClick){
        val arrow=painterResource(Res.drawable.arrow_forward)
        if(back) Icon(arrow,null,Modifier.padding(end=6.dp).size(18.dp).rotate(180f))
        Text(label)
        if(!back) Icon(arrow,null,Modifier.padding(start=6.dp).size(18.dp))
    }
}
@Composable private fun Panel(content:@Composable ColumnScope.()->Unit){Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(colors.surface).padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp),content=content)}
@Composable private fun Line(a:String,b:String){Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Text(a,Modifier.weight(1f),fontSize=15.sp);Text(b,color=colors.primary,fontSize=14.sp)}}
@Composable private fun ScheduleCard(plan:Plan,time:String,enabled:Boolean,expanded:Boolean,detail:String,
                                    onExpand:()->Unit,onToggle:(Boolean)->Unit,onEdit:()->Unit){
    val alarm=plan==wake
    val shape=RoundedCornerShape(20.dp)
    Column(Modifier.fillMaxWidth().clip(shape).background(if(alarm) colors.primary else colors.surface)){
        val text=if(alarm) colors.onPrimary else colors.onSurface
        Row(Modifier.fillMaxWidth().clickable(onClick=onExpand).semantics {stateDescription=if(expanded)"已展开" else "已收起"}.padding(horizontal=16.dp,vertical=10.dp),verticalAlignment=Alignment.CenterVertically){
            Text(time,color=text,fontSize=27.sp,fontWeight=FontWeight.SemiBold,modifier=Modifier.width(88.dp))
            Column(Modifier.weight(1f)){Text(plan.name,color=text,fontSize=17.sp,fontWeight=FontWeight.Medium);Text(if(alarm)"闹钟 · 工作日" else "通知",color=text.copy(alpha=.8f),fontSize=12.sp)}
            Icon(painterResource(Res.drawable.expand_more),null,Modifier.padding(end=8.dp).size(24.dp).rotate(if(expanded) 180f else 0f),tint=text)
            Switch(enabled,onToggle,modifier=Modifier.semantics {contentDescription="${plan.name}开关"},
                colors=SwitchDefaults.colors(checkedTrackColor=if(alarm) colors.onPrimary else colors.primary,checkedThumbColor=if(alarm) colors.primary else colors.onPrimary))
        }
        if(expanded) Column(Modifier.fillMaxWidth().background(colors.surface).padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text(plan.message,fontSize=14.sp);Text(detail,color=colors.primary,fontSize=14.sp)
            NavigationButton(if(alarm)"日期调整" else "接收设备",onClick=onEdit)
        }
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable private fun Gallery(){
 var dark by remember{mutableStateOf(false)};var narrow by remember{mutableStateOf(true)};var story by remember{mutableIntStateOf(0)}
 val disabled=remember { mutableStateMapOf<String,Boolean>() }
 var expanded by remember { mutableStateOf<Plan?>(null) }
 var adjustment by remember{mutableIntStateOf(0)}
 val read=remember { mutableStateMapOf<String,Boolean>() }
 var detail by remember{mutableStateOf<Plan?>(null)}
 var selected by remember{mutableStateOf(notices.first())}
 var comparing by remember{mutableStateOf(false)}
 val targetSets=remember{mutableStateMapOf<String,Set<String>>()}
 val targets=targetSets[selected.id] ?: defaultTargets
 val current=if(comparing) baseline else stories[story]
 val exhibit=remember{Exhibit()}
 val prototype=remember { AlarmPrototype() }
 val scheme=if(dark) darkColorScheme(primary=Color(0xffa4d4c3),onPrimary=ink,background=Color(0xff142120),surface=Color(0xff20302e),surfaceVariant=Color(0xff354641),onSurface=Color(0xffe0eee7),onSurfaceVariant=Color(0xffd1ded7)) else lightColorScheme(primary=Color(0xff327064),onPrimary=Color.White,background=mist,surface=Color(0xfffcfdf9),surfaceVariant=Color(0xffe3ece4),onSurface=ink,onSurfaceVariant=Color(0xff43645b))
 MaterialTheme(colorScheme=scheme){Surface(color=colors.background,contentColor=colors.onSurface){Row(Modifier.fillMaxSize()){
   Column(Modifier.width(224.dp).fillMaxHeight().background(colors.surface).verticalScroll(rememberScrollState()).padding(16.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
    Spacer(Modifier.height(12.dp));Label("ACKBELL  /  01");Text("界面展厅",fontSize=27.sp,fontWeight=FontWeight.SemiBold);Spacer(Modifier.height(18.dp))
    stories.forEachIndexed{i,s->Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if(!comparing && story==i) colors.surfaceVariant else Color.Transparent).clickable{story=i;comparing=false;detail=null}.padding(10.dp)){Text("0${i+1}",color=colors.primary,fontSize=13.sp);Spacer(Modifier.width(10.dp));Text(s.title,fontSize=15.sp)}}
    HorizontalDivider(Modifier.padding(vertical=8.dp))
    Label("使用场景");Text(current.scenario,fontSize=14.sp,lineHeight=21.sp)
    Spacer(Modifier.height(4.dp));Label("操作逻辑");Text(current.logic,fontSize=14.sp,lineHeight=21.sp)
    NavigationButton(if(comparing)"返回设计故事" else "对照现版提醒页",back=comparing){comparing=!comparing;detail=null}
   }
   Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal=20.dp,vertical=14.dp),horizontalAlignment=Alignment.CenterHorizontally){
    Row(Modifier.fillMaxWidth(),verticalAlignment=Alignment.CenterVertically){Column(Modifier.weight(1f)){Label(if(comparing) "已发布  /  Material 3" else "PRISM  /  视觉提案");Text(current.title,fontWeight=FontWeight.SemiBold,fontSize=21.sp)};Pill(if(narrow)"手机宽度" else "桌面宽度",false){narrow=!narrow};Spacer(Modifier.width(8.dp));Pill(if(dark)"深色" else "浅色",false){dark=!dark}}
    Spacer(Modifier.height(12.dp));HorizontalDivider();Spacer(Modifier.height(10.dp));
    Box(Modifier.widthIn(max=if(narrow) 378.dp else 900.dp).fillMaxWidth().weight(1f)){
    if(comparing){MaterialTheme(colorScheme=if(dark) darkColorScheme() else lightColorScheme()){ReminderScreen(exhibit)}} else key(story){Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(vertical=6.dp),verticalArrangement=Arrangement.spacedBy(12.dp)){
     when(story){0->{
        Label("工作日  /  12 月 2 日");Text("我的安排",fontSize=27.sp,fontWeight=FontWeight.SemiBold)
        for(p in plans){
            val time=if(p!=wake) p.time else listOf(wake.time,"08:50","09:00",wake.time)[adjustment]
            val shown=if(p==wake && adjustment==3) "暂停" else time
            ScheduleCard(p,shown,disabled[p.id]!=true,expanded==p,
                if(p==wake) "平时 ${wake.time} · 关联任务：书房电脑开机" else "接收设备：${targetNames(targetSets[p.id] ?: defaultTargets)}",
                onExpand={expanded=if(expanded==p)null else p},onToggle={disabled[p.id]=!it},
                onEdit={if(p==wake) story=1 else {selected=p;story=3}})
        }
     }
     1->{Panel{Label("调整区间");Text("12 月 2 日 — 12 月 6 日",fontSize=22.sp,fontWeight=FontWeight.SemiBold);Text("工作日起床 · 平时 ${wake.time}",fontSize=14.sp)};Panel{Label("这一段时间只采用一种调整");listOf("按平时规则","推迟 10 分钟","指定 09:00","暂停响铃").forEachIndexed{i,s->Row(Modifier.fillMaxWidth().clickable{adjustment=i}.padding(vertical=4.dp),verticalAlignment=Alignment.CenterVertically){RadioButton(adjustment==i,null);Spacer(Modifier.width(12.dp));Text(s)}}};Panel{Line("12 月 7 日起","恢复平时规则");NavigationButton("查看首页预览"){story=0}}}
     2->{
        Panel{Label("收件箱 · 当天历史");Text("${notices.count{read[it.id]!=true}} 条未读",fontSize=30.sp,fontWeight=FontWeight.Medium)}
        notices.forEach { p->val done=read[p.id]==true
            Panel {Line("${p.time}   ${p.name}",if(done)"已读" else "未读");Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){Pill("查看详情",false){detail=p};Pill(if(done)"取消已读" else "标记已读",true){read[p.id]=!done}}}
        }
     }
     3->{
        FlowRow(horizontalArrangement=Arrangement.spacedBy(5.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){notices.forEach{p->Pill(p.name,selected==p){selected=p}}}
        Panel { Label("提醒计划");Text(selected.name,fontSize=24.sp,fontWeight=FontWeight.SemiBold);Line("示例发生时间","12 月 2 日 · ${selected.time}") }
        Panel { Label("接收设备");devices.forEach { device ->
            val checked=device.id in targets
            val canToggle=!checked || targets.size>1
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable(enabled=canToggle){ targetSets[selected.id]=if(checked) targets-device.id else targets+device.id }.padding(4.dp),verticalAlignment=Alignment.CenterVertically){
                Text(device.name,Modifier.weight(1f));Checkbox(checked,null,enabled=canToggle)
            }
        };Text("至少保留一台设备",fontSize=13.sp,color=colors.onSurfaceVariant) }
     }
     4 -> AlarmEditorStory(prototype) { story=6 }
     5 -> SettingsStory(prototype)
     6 -> LateWakeStory(prototype)
     }
    }}}
   }
  }};detail?.let{ p->val done=read[p.id]==true
      AlertDialog(onDismissRequest={detail=null},title={Text("${p.time}   ${p.name}")},text={Text(p.message)},confirmButton={TextButton(onClick={read[p.id]=!done;detail=null}){Text(if(done)"取消已读" else "标记已读")}},dismissButton={TextButton(onClick={detail=null}){Text("关闭")}})
  }
 }
}
fun main()= application {Window(onCloseRequest=::exitApplication,title="Ackbell · Compose UI Gallery",state=rememberWindowState(width=900.dp,height=680.dp)){Gallery()}}
