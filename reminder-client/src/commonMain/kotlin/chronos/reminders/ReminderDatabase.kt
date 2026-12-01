package chronos.reminders

import androidx.room.*

@Entity data class Setting(@PrimaryKey val name:String,val value:String)
@Entity(primaryKeys=["ruleId","at"], indices=[Index("unread"),Index("upload")]) data class CachedItem(val ruleId:String,val at:Long,val payload:String,val upload:Boolean,val unread:Boolean)
@Entity data class PendingChange(@PrimaryKey(autoGenerate=true) val seq:Long=0,val payload:String)
@Dao interface ReminderDao {
    @Query("SELECT value FROM Setting WHERE name=:name") suspend fun setting(name:String):String?
    @Upsert suspend fun set(value:Setting)
    @Query("SELECT * FROM CachedItem ORDER BY at DESC,ruleId") suspend fun history():List<CachedItem>
    @Query("SELECT * FROM CachedItem WHERE unread=1") suspend fun unread():List<CachedItem>
    @Query("SELECT * FROM CachedItem WHERE upload=1 ORDER BY at,ruleId LIMIT 16") suspend fun uploads():List<CachedItem>
    @Query("SELECT * FROM CachedItem WHERE ruleId=:id AND at=:at") suspend fun item(id:String,at:Long):CachedItem?
    @Insert(onConflict=OnConflictStrategy.IGNORE) suspend fun create(value:CachedItem):Long
    @Upsert suspend fun store(value:CachedItem)
    @Query("UPDATE CachedItem SET upload=0 WHERE ruleId=:id AND at=:at") suspend fun uploaded(id:String,at:Long)
    @Query("DELETE FROM CachedItem WHERE ruleId=:id AND at=:at") suspend fun rejected(id:String,at:Long)
    @Query("SELECT * FROM PendingChange ORDER BY seq") suspend fun pending():List<PendingChange>
    @Query("SELECT * FROM PendingChange ORDER BY seq LIMIT 64") suspend fun pendingUpload():List<PendingChange>
    @Insert suspend fun enqueue(value:PendingChange)
    @Query("DELETE FROM PendingChange WHERE seq<=:seq") suspend fun sent(seq:Long)
}
@Database(entities=[Setting::class,CachedItem::class,PendingChange::class],version=1)
@ConstructedBy(ReminderConstructor::class)
abstract class ReminderDatabase : RoomDatabase() { abstract fun dao():ReminderDao }
@Suppress("NO_ACTUAL_FOR_EXPECT")
expect object ReminderConstructor : RoomDatabaseConstructor<ReminderDatabase> { override fun initialize():ReminderDatabase }
