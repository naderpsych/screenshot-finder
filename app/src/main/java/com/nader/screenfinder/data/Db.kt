package com.nader.screenfinder.data

import android.content.Context
import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Transaction
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Fts4
import androidx.room.FtsOptions
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Update
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Entity(tableName = "shots", indices = [
    androidx.room.Index(value=["failed","scanned","date"]),
    androidx.room.Index(value=["failed","scanned","deepDone","date"]),
    androidx.room.Index(value=["ocrVersion","failed"])
])
data class Shot(
    @PrimaryKey val id: Long,
    val name: String,
    val date: Long,
    val sourceApp: String? = null,
    val text: String? = null,
    val norm: String? = null,
    val labels: String? = null,
    val category: String? = null,
    val source: String? = null,
    /** fast pass done (latin OCR + first categorization) */
    val scanned: Boolean = false,
    val clipDone: Boolean = false,
    /** extended text pass complete (independent of visual search) */
    val deepDone: Boolean = false,
    /** hebrew/arabic OCR already ran for this shot */
    val heavyOcr: Boolean = false,
    /** CLIP fingerprint, int8 packed */
    val emb: ByteArray? = null,
    /** category set by the user - locks the shot and teaches the app */
    val userCat: String? = null,
    @ColumnInfo(defaultValue = "0") val failed: Boolean = false,
    @ColumnInfo(defaultValue = "0") val ocrVersion: Int = 0,
    val secondary: String? = null,
    @ColumnInfo(defaultValue = "0") val layoutVersion: Int = 0
) {
    override fun equals(other: Any?) = other is Shot && other.id == id
    override fun hashCode() = id.hashCode()
}

@Fts4(contentEntity = Shot::class, tokenizer = FtsOptions.TOKENIZER_UNICODE61)
@Entity(tableName = "shots_fts")
data class ShotFts(
    val norm: String?,
    val labels: String?,
    val source: String?,
    val name: String
)

@Entity(tableName = "rules")
data class UserRule(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val keywords: String
)

data class ScanStats(val total:Int, val done:Int, val deep:Int, val topics:Int, val failed:Int, val pendingFailures:Int)
data class CardShot(val id: Long, val category: String?, val source: String?, val secondary: String? = null, val sourceApp: String? = null, val name:String = "")
data class TopicStamp(val id:Long,val category:String?,val secondary:String?,val source:String?,
    val sourceApp:String?,val userCat:String?,val deepDone:Boolean,val layoutVersion:Int,val chars:Int)
data class TopicText(val id:Long,val body:String)
data class CatCount(val category: String?, val cnt: Int)
data class IdEmb(val id: Long, val emb: ByteArray?, val category: String?)

@Dao
interface ShotDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertAll(s: List<Shot>)

    @Update
    suspend fun update(s: Shot)

    @Query("SELECT id FROM shots")
    suspend fun allIds(): List<Long>

    @Query("DELETE FROM shots WHERE id IN (:ids)")
    suspend fun delete(ids: List<Long>)

    @Query("SELECT * FROM shots WHERE id=:id")
    suspend fun one(id: Long): Shot?

    @Query("SELECT * FROM shots WHERE id > :after ORDER BY id LIMIT 100")
    suspend fun batchAfter(after: Long): List<Shot>

    @Query("""SELECT * FROM shots WHERE scanned=1 AND userCat IS NULL AND id>:after
        AND (category IN (:names) OR secondary IN (:names)) ORDER BY id LIMIT 80""")
    suspend fun guessedTopics(after:Long,names:List<String>):List<Shot>

    @Query("""UPDATE shots SET category=:primaryName, secondary=:other
        WHERE id=:id AND category IS :old AND secondary IS :oldOther AND norm IS :oldText AND userCat IS NULL""")
    suspend fun replaceGuess(id:Long,old:String?,oldOther:String?,oldText:String?,primaryName:String,other:String?)

    @Query("UPDATE shots SET failed=1 WHERE id=:id")
    suspend fun markFailed(id: Long)

    @Query("SELECT COUNT(*) FROM shots WHERE failed=1")
    suspend fun failedCount(): Int

    @Query("UPDATE shots SET failed=0, deepDone=0 WHERE failed=1")
    suspend fun retryFailed()

    @Query("UPDATE shots SET failed=0, deepDone=0, ocrVersion=-1 WHERE id=:id")
    suspend fun retryOne(id: Long)

    @Query("UPDATE shots SET deepDone=0 WHERE ocrVersion=0 AND scanned=1")
    suspend fun upgradeOcr()

    @Query("SELECT * FROM shots WHERE scanned=1 AND layoutVersion<2 AND (category='מתכונים' OR secondary='מתכונים') AND userCat IS NULL AND id>:after ORDER BY id LIMIT 24")
    suspend fun oldRecipes(after: Long): List<Shot>

    @Query("""SELECT * FROM shots WHERE scanned=1 AND layoutVersion<3 AND id>:after AND
        (text LIKE '%create%story%' OR text LIKE '%your story%' OR text LIKE '%יצירת סטורי%'
         OR text LIKE '%إنشاء قصة%' OR text LIKE '%reels%see all%' OR text LIKE '%what%s on your mind%'
         OR ((sourceApp LIKE '%facebook%' OR text LIKE '%facebook%') AND
            (text LIKE '%story%' OR text LIKE '%reels%' OR text LIKE '%sponsored%')))
        ORDER BY id LIMIT 12""")
    suspend fun oldTrays(after:Long):List<Shot>

    @Query("""UPDATE shots SET layoutVersion=3, norm=:norm, source=:publisher,
        category=COALESCE(userCat,:topic), secondary=CASE WHEN userCat IS NULL THEN :other ELSE NULL END,
        labels=NULL, emb=NULL, deepDone=0, clipDone=0
        WHERE id=:id AND layoutVersion<3""")
    suspend fun focusTray(id:Long,norm:String,publisher:String?,topic:String,other:String?)

    @Query("UPDATE shots SET category=:category, secondary=:other, source=:source, layoutVersion=2 WHERE id=:id AND (category='מתכונים' OR secondary='מתכונים') AND userCat IS NULL AND layoutVersion<2")
    suspend fun fixRecipe(id: Long, category: String, other: String?, source: String?)


    @Query("SELECT * FROM shots WHERE failed=0 AND ocrVersion=-1 LIMIT 1")
    suspend fun priority(): Shot?

    @Query("SELECT COUNT(*) FROM shots WHERE failed=1 AND scanned=0")
    suspend fun fastFailures(): Int

    @Query("UPDATE shots SET scanned=1, layoutVersion=3, secondary=CASE WHEN userCat IS NULL THEN :other ELSE NULL END, text=:text, norm=:norm, category=COALESCE(userCat,:category), source=:source WHERE id=:id AND scanned=0")
    suspend fun saveQuick(id: Long, text: String, norm: String, category: String, source: String?, other: String? = null)


    @Transaction
    suspend fun saveScan(result: Shot) {
        val current = one(result.id) ?: return
        if (current.name != result.name || current.date != result.date) return
        update(result.copy(secondary = if (current.userCat == null) result.secondary else null, userCat = current.userCat, category = current.userCat ?: result.category))
    }

    @Query("UPDATE shots SET category=COALESCE(userCat,:category,category), labels=:labels WHERE id=:id")
    suspend fun finishBrain(id: Long, category: String?, labels: String)

    // ---- two-pass scanning ----
    @Query("SELECT * FROM shots WHERE failed=0 AND scanned=0 ORDER BY date DESC LIMIT :n")
    suspend fun unscanned(n: Int): List<Shot>

    @Query("SELECT * FROM shots WHERE failed=0 AND scanned=1 AND deepDone=0 ORDER BY date DESC LIMIT :n")
    suspend fun needDeep(n: Int): List<Shot>

    @Query("SELECT COUNT(*) FROM shots")
    suspend fun countAll(): Int

    @Query("SELECT COUNT(*) FROM shots WHERE scanned=1")
    suspend fun countScanned(): Int

    @Query("SELECT COUNT(*) FROM shots WHERE deepDone=1")
    suspend fun countDeep(): Int

    /** shots that already landed in a real category, not the provisional one and not unclassified */
    @Query("SELECT COUNT(*) FROM shots WHERE scanned=1 AND category IS NOT NULL AND category != 'לא מסווג'")
    suspend fun countOrganized(): Int

    @Query("SELECT COUNT(*) AS total, COALESCE(SUM(scanned),0) AS done, COALESCE(SUM(deepDone),0) AS deep, COUNT(CASE WHEN scanned=1 AND category!='לא מסווג' THEN 1 END) AS topics, COALESCE(SUM(failed),0) AS failed, COUNT(CASE WHEN failed=1 AND scanned=0 THEN 1 END) AS pendingFailures FROM shots")
    suspend fun stats(): ScanStats

    @Query("SELECT * FROM shots WHERE id>:after AND scanned=1 AND layoutVersion<2 AND userCat IS NULL AND category='לא מסווג' AND (source='kan.org' OR text LIKE '%kan.org.il%' OR text LIKE '%kan-news%' OR text LIKE '%כאן חדשות%' OR text LIKE '%haaretz%' OR sourceApp IN ('הארץ','Haaretz','כאן חדשות') OR text LIKE '%grand theft%' OR text LIKE '%prince of persia%' OR text LIKE '%lost vikings%' OR text LIKE '%rayman%' OR text LIKE '%diablo%') ORDER BY id LIMIT 100")
    suspend fun oldTopics(after:Long):List<Shot>

    @Query("UPDATE shots SET category=:cat,source=COALESCE(:src,source) WHERE id=:id AND category='לא מסווג' AND userCat IS NULL")
    suspend fun updateTopic(id:Long, cat:String, src:String?)

    @Query("SELECT id,category,secondary,source,sourceApp,userCat,deepDone,layoutVersion,COALESCE(length(norm),0) AS chars FROM shots WHERE scanned=1")
    suspend fun topicStamps():List<TopicStamp>

    @Query("SELECT id,substr(COALESCE(norm,''),1,2400) AS body FROM shots WHERE id IN (:ids)")
    suspend fun topicTexts(ids:List<Long>):List<TopicText>

    // ---- browsing / search ----
    @Query("SELECT id,category,source,secondary,sourceApp,name FROM shots WHERE (:cat IS NULL OR category=:cat OR secondary=:cat) ORDER BY date DESC,id DESC")
    suspend fun browse(cat: String?): List<CardShot>

    @Query("SELECT s.id,s.category,s.source,s.secondary,s.sourceApp,s.name FROM shots s JOIN shots_fts f ON s.id=f.rowid WHERE shots_fts MATCH :q AND (:cat IS NULL OR s.category=:cat OR s.secondary=:cat) ORDER BY s.date DESC,s.id DESC")
    suspend fun search(q: String, cat: String? = null): List<CardShot>

    @Query("SELECT id,category,source,secondary,sourceApp,name FROM shots WHERE id IN (:ids) AND (:cat IS NULL OR category=:cat OR secondary=:cat)")
    suspend fun visualCards(ids: List<Long>, cat: String?): List<CardShot>

    @Query("SELECT category, COUNT(*) cnt FROM (SELECT category FROM shots WHERE scanned=1 UNION ALL SELECT secondary AS category FROM shots WHERE scanned=1 AND secondary IS NOT NULL AND secondary != category) GROUP BY category ORDER BY cnt DESC")
    suspend fun cats(): List<CatCount>

    // ---- user rules ----
    @Query("SELECT * FROM rules")
    suspend fun rules(): List<UserRule>

    @Insert
    suspend fun addRule(r: UserRule)

    @Query("SELECT * FROM shots WHERE scanned=1 AND norm LIKE '%' || :kw || '%'")
    suspend fun candidates(kw: String): List<Shot>

    @Query("UPDATE shots SET deepDone=0")
    suspend fun resetDeep()

    @Query("SELECT * FROM shots WHERE scanned=1")
    suspend fun allScanned(): List<Shot>

    @Query("SELECT * FROM shots WHERE category=:c AND scanned=1")
    suspend fun allInCategory(c: String): List<Shot>

    // ---- learning from the user ----
    @Query("UPDATE shots SET userCat=:c, category=:c, secondary=NULL WHERE id=:id")
    suspend fun setUserCat(id: Long, c: String)

    @Query("SELECT id, emb, userCat AS category FROM shots WHERE userCat IS NOT NULL AND emb IS NOT NULL")
    suspend fun teachers(): List<IdEmb>

    @Query("SELECT id, emb, category FROM shots WHERE emb IS NOT NULL AND userCat IS NULL")
    suspend fun students(): List<IdEmb>

    @Query("UPDATE shots SET category=:c WHERE id=:id AND userCat IS NULL")
    suspend fun setAutoCat(id: Long, c: String)

    @Query("SELECT * FROM shots WHERE emb IS NOT NULL AND userCat IS NULL AND (category IS NULL OR category='לא מסווג') ORDER BY date DESC LIMIT :n")
    suspend fun unclassifiedWithEmb(n: Int): List<Shot>

    // ---- visual search ----
    @Query("SELECT id, emb, category FROM shots WHERE emb IS NOT NULL")
    suspend fun allEmb(): List<IdEmb>

    @Query("SELECT * FROM shots WHERE id IN (:ids)")
    suspend fun byIds(ids: List<Long>): List<Shot>

    // ---- context sharing between shots taken around the same time ----
    @Query("SELECT * FROM shots WHERE date BETWEEN :from AND :to AND id != :id AND text IS NOT NULL AND length(text) > 60 LIMIT 6")
    suspend fun neighbors(id: Long, from: Long, to: Long): List<Shot>

    // ---- self organizing ----
    @Query("""SELECT * FROM shots WHERE scanned=1 AND userCat IS NULL AND id>:after
        AND (category LIKE 'כתבות · %' OR (category=source AND source IS NOT NULL)
        OR (category IN ('כתבות','לא מסווג') AND
        (source IS NOT NULL OR sourceApp IN ('הארץ','Haaretz','mako','ynet','מעריב','כאן חדשות')
        OR norm LIKE '%אבחון פסיכו%' OR norm LIKE '%אפשרות להשתלב בעבודה%'
        OR norm LIKE '%maariv%' OR norm LIKE '%israelhayom%')))
        AND category NOT IN (SELECT name FROM rules) ORDER BY id LIMIT 100""")
    suspend fun legacyTopics(after:Long):List<Shot>

    @Query("""UPDATE shots SET category=:topic,source=:publisher WHERE id=:id
        AND userCat IS NULL AND category=:before AND norm IS :oldNorm""")
    suspend fun regroup(id:Long,before:String,oldNorm:String?,topic:String,publisher:String?)

    @Query("SELECT labels FROM shots WHERE category='לא מסווג' AND labels IS NOT NULL AND labels != ''")
    suspend fun unclassifiedLabels(): List<String>

    @Query("UPDATE shots SET category=:tag WHERE category='לא מסווג' AND labels LIKE '%' || :tag || '%' AND userCat IS NULL")
    suspend fun adoptTag(tag: String): Int

    @Query("SELECT * FROM shots WHERE category='לא מסווג' AND scanned=1 AND text IS NOT NULL AND text != '' AND (labels IS NULL OR labels NOT LIKE '%🧠%') ORDER BY date DESC LIMIT :n")
    suspend fun needBrain(n: Int): List<Shot>
}

@Database(entities = [Shot::class, ShotFts::class, UserRule::class], version = 6, exportSchema = false)
abstract class Db : RoomDatabase() {
    abstract fun dao(): ShotDao

    companion object {
        private val M12 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shots ADD COLUMN clipDone INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val M23 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shots ADD COLUMN deepDone INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE shots ADD COLUMN heavyOcr INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE shots ADD COLUMN emb BLOB")
                db.execSQL("ALTER TABLE shots ADD COLUMN userCat TEXT")
                // shots fully scanned by older versions already went through hebrew/arabic OCR
                db.execSQL("UPDATE shots SET heavyOcr = 1 WHERE scanned = 1")
            }
        }

        private val M34 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shots ADD COLUMN failed INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE shots ADD COLUMN ocrVersion INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val M45 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE shots ADD COLUMN secondary TEXT")
                db.execSQL("ALTER TABLE shots ADD COLUMN layoutVersion INTEGER NOT NULL DEFAULT 0")
            }
        }

        private val M56 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX index_shots_failed_scanned_date ON shots(failed,scanned,date)")
                db.execSQL("CREATE INDEX index_shots_failed_scanned_deepDone_date ON shots(failed,scanned,deepDone,date)")
                db.execSQL("CREATE INDEX index_shots_ocrVersion_failed ON shots(ocrVersion,failed)")
            }
        }

        fun temporary(c: Context, name: String): Db =
            Room.databaseBuilder(c, Db::class.java, name)
                .setJournalMode(RoomDatabase.JournalMode.TRUNCATE)
                .addMigrations(M12, M23, M34, M45, M56).build()

        @Volatile
        private var inst: Db? = null
        fun get(c: Context): Db = inst ?: synchronized(this) {
            inst ?: Room.databaseBuilder(c.applicationContext, Db::class.java, "shots.db")
                .addMigrations(M12, M23, M34, M45, M56)
                .build().also { inst = it }
        }
    }
}
