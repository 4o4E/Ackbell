package chronos.reminders.desktop

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import chronos.reminders.*
import kotlinx.coroutines.*
import java.nio.file.*
import java.util.Base64

/** DPAPI 仅当前登录 Windows 用户可以解密，令牌不进命令行、环境变量或数据库。 */
private class ProtectedConnection(private val path:Path):SecretStore {
    private var cached:Connection?=null
    private fun dpapi(input:ByteArray,protect:Boolean):ByteArray {
        val method=if(protect) "Protect" else "Unprotect"
        val command="Add-Type -AssemblyName System.Security; "+
            "[Convert]::ToBase64String([Security.Cryptography.ProtectedData]::${method}([Convert]::FromBase64String([Console]::In.ReadToEnd()),\$null,[Security.Cryptography.DataProtectionScope]::CurrentUser))"
        val p=ProcessBuilder("powershell.exe","-NoProfile","-NonInteractive","-Command",command).start()
        p.outputStream.bufferedWriter().use{ it.write(Base64.getEncoder().encodeToString(input)) }; val output=p.inputStream.bufferedReader().use{it.readText()}
        check(p.waitFor()==0) { "Windows 凭证保护操作失败" }; return Base64.getDecoder().decode(output.trim())
    }
    @Synchronized override fun get():Connection? {
        cached?.let { return it }; if(!Files.exists(path)) return null
        val (url,token)=dpapi(Files.readAllBytes(path),false).decodeToString().split('\n',limit=2); return Connection(url,token).also{cached=it}
    }
    @Synchronized override fun set(connection:Connection) {
        val bytes=dpapi((connection.endpoint+"\n"+connection.token).encodeToByteArray(),true); val tmp=Files.createTempFile(path.parent,"connection-",".new")
        try { Files.write(tmp,bytes); Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING) } finally { Files.deleteIfExists(tmp) }; cached=connection
    }
}
fun desktopClient():ReminderClient {
    val dir=desktopDataDirectory().toPath()
    val db=Room.databaseBuilder<ReminderDatabase>(name=dir.resolve("reminders.db").toString(),factory={ReminderConstructor.initialize()}).setDriver(BundledSQLiteDriver()).setQueryCoroutineContext(Dispatchers.IO).build()
    val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO); lateinit var client:ReminderClient
    client=ReminderClient(db,ProtectedConnection(dir.resolve("connection.dpapi")),System.getenv("COMPUTERNAME") ?: "Windows",onPending={ scope.launch { try { client.sync() } catch(_:java.io.IOException) { /* 离线操作已落盘，由周期同步续传。 */ } catch(_:IllegalStateException) { /* sync 已向界面发布服务端拒绝的具体原因。 */ } } })
    return client
}
