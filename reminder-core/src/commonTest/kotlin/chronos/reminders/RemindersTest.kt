package chronos.reminders
import kotlin.test.*
class RemindersTest {
    private val rule=Rule("work","收件","",1000,60_000,setOf("phone"))
    @Test fun incrementalResponseWithoutRuleOrDeviceChanges() {
        val reply=kotlinx.serialization.json.Json.decodeFromString<SyncReply>("""{"cursor":2,"configVersion":1,"items":[]}""")
        assertNull(reply.rules); assertNull(reply.devices); assertEquals(2L,reply.cursor)
    }
    @Test fun sharedOccurrenceAcrossResume() {
        assertEquals(listOf(61000L,121000L),occurrences(rule,1000,121000).toList())
        assertNull(nextAt(rule,Long.MAX_VALUE)); assertNull(nextAt(rule.copy(interval=0),1000))
        assertEquals(emptyList(),occurrences(rule.copy(enabled=false),0,121000).toList())
    }
    @Test fun staleConfirmationCannotCloseReopenedItem() {
        val i=Item("work",1000,"收件","",rule.targets)
        val a=Action("a","work",1000,0,true); val read=applyAction(i,a)
        assertTrue(read.read); assertEquals(read,applyAction(read,a))
        val reopened=applyAction(read,a.copy(id="b",read=false,generation=1)); assertFalse(reopened.read)
        assertEquals(reopened,applyAction(reopened,a)); assertEquals(2L,reopened.generation)
    }
}
