package org.aloha.assistant.footprint

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.io.Writer

/** App-private, encrypted L0 observations. No cache eviction or cloud writes. */
internal class FootprintStore(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "footprint.db", null, 4) {
    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE fixes (id TEXT PRIMARY KEY NOT NULL, nonce BLOB NOT NULL, payload BLOB NOT NULL)")
        createDiagnostics(db)
        createDelivery(db)
        createSync(db)
    }
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        check(oldVersion in 1..3 && newVersion==4) { "No destructive migration" }
        if(oldVersion==1) createDiagnostics(db)
        if(oldVersion<3) createDelivery(db)
        createSync(db)
    }

    private fun createDelivery(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE delivery (scope TEXT NOT NULL, id TEXT NOT NULL, PRIMARY KEY(scope,id))")
    }
    data class Pending(val id:String,val payload:String)
    /** Pending records remain durable across restarts, scoped to the authenticated destination. */
    fun pending(scope:String,limit:Int=100):List<Pending> {
        require(scope.isNotBlank() && limit in 1..500)
        val result=mutableListOf<Pending>()
        for(table in listOf("fixes","diagnostics")) {
            if(result.size>=limit) break
            readableDatabase.rawQuery("SELECT r.id,r.nonce,r.payload FROM $table r WHERE NOT EXISTS (SELECT 1 FROM delivery d WHERE d.scope=? AND d.id=r.id) ORDER BY r.rowid LIMIT ?",arrayOf(scope,(limit-result.size).toString())).use { rows ->
                val cipher=Cipher.getInstance("AES/GCM/NoPadding")
                while(rows.moveToNext()) {
                    val id=rows.getString(0)
                    cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,rows.getBlob(1)))
                    cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
                    result.add(Pending(id,String(cipher.doFinal(rows.getBlob(2)),Charsets.UTF_8)))
                }
            }
        }
        return result
    }
    fun acknowledge(scope:String,submitted:Set<String>,ack:Set<String>) {
        require(scope.isNotBlank() && ack.all { it in submitted })
        val db=writableDatabase
        db.beginTransaction()
        try {
            ack.forEach { id -> db.insertWithOnConflict("delivery",null,ContentValues().apply { put("scope",scope);put("id",id) },SQLiteDatabase.CONFLICT_IGNORE) }
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    // Separate delivery ledger; no existing observation is rewritten or deleted.
    private fun createSync(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE sync_scope (scope TEXT PRIMARY KEY, fixes_after INTEGER NOT NULL, diagnostics_after INTEGER NOT NULL)")
        db.execSQL("CREATE TABLE sync_batch (scope TEXT PRIMARY KEY, capture TEXT NOT NULL, ids TEXT NOT NULL)")
    }
    private fun maxRow(db: SQLiteDatabase, table: String): Long =
        db.rawQuery("SELECT COALESCE(MAX(rowid),0) FROM $table",null).use { check(it.moveToFirst());it.getLong(0) }
    fun activateScope(scope:String) {
        val db=writableDatabase
        db.beginTransaction()
        try {
            db.insertWithOnConflict("sync_scope",null,ContentValues().apply {
                put("scope",scope);put("fixes_after",maxRow(db,"fixes"));put("diagnostics_after",maxRow(db,"diagnostics"))
            },SQLiteDatabase.CONFLICT_IGNORE)
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }
    private fun cutoff(scope:String,table:String):Long=readableDatabase.rawQuery(
        "SELECT ${if(table=="fixes") "fixes_after" else "diagnostics_after"} FROM sync_scope WHERE scope=?",arrayOf(scope)
    ).use { check(it.moveToFirst());it.getLong(0) }
    private fun readPending(rows:android.database.Cursor):Pending {
        val id=rows.getString(0)
        val cipher=Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key,GCMParameterSpec(128,rows.getBlob(1)))
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        return Pending(id,String(cipher.doFinal(rows.getBlob(2)),Charsets.UTF_8))
    }
    fun syncPendingCount(scope:String):Long=listOf("fixes","diagnostics").sumOf { table ->
        readableDatabase.rawQuery("SELECT COUNT(*) FROM $table r WHERE r.rowid>? AND NOT EXISTS (SELECT 1 FROM delivery d WHERE d.scope=? AND d.id=r.id)",arrayOf(cutoff(scope,table).toString(),scope)).use { check(it.moveToFirst());it.getLong(0) }
    }
    fun syncBatch(scope:String):TraceBatch? {
        val db=writableDatabase
        db.beginTransaction()
        try {
            val existing=db.rawQuery("SELECT capture,ids FROM sync_batch WHERE scope=?",arrayOf(scope)).use { c ->
                if(c.moveToFirst()) c.getString(0) to org.json.JSONArray(c.getString(1)) else null
            }
            val result=if(existing!=null) {
                val rows=(0 until existing.second.length()).map { i ->
                    val id=existing.second.getString(i)
                    listOf("fixes","diagnostics").firstNotNullOfOrNull { table ->
                        db.rawQuery("SELECT id,nonce,payload FROM $table WHERE id=? AND rowid>?",arrayOf(id,cutoff(scope,table).toString())).use { if(it.moveToFirst())readPending(it) else null }
                    } ?: error("Pending batch record missing")
                }
                TraceBatch.build(existing.first,rows)
            } else {
                val candidates=listOf("fixes","diagnostics").flatMap { table ->
                    db.rawQuery("SELECT r.id,r.nonce,r.payload FROM $table r WHERE r.rowid>? AND NOT EXISTS (SELECT 1 FROM delivery d WHERE d.scope=? AND d.id=r.id) ORDER BY r.rowid LIMIT 100",arrayOf(cutoff(scope,table).toString(),scope)).use { c ->
                        buildList { while(c.moveToNext())add(readPending(c)) }
                    }
                }
                TraceBatch.select(candidates)?.also { batch ->
                    db.insertOrThrow("sync_batch",null,ContentValues().apply {
                        put("scope",scope);put("capture",batch.captureId);put("ids",org.json.JSONArray(batch.ids).toString())
                    })
                }
            }
            db.setTransactionSuccessful()
            return result
        } finally { db.endTransaction() }
    }
    fun finishBatch(scope:String,batch:TraceBatch,ack:Set<String>) {
        require(ack==batch.ids.toSet())
        val db=writableDatabase
        db.beginTransaction()
        try {
            val current=db.rawQuery("SELECT capture FROM sync_batch WHERE scope=?",arrayOf(scope)).use { if(it.moveToFirst())it.getString(0) else null }
            check(current==batch.captureId)
            ack.forEach { id -> db.insertWithOnConflict("delivery",null,ContentValues().apply { put("scope",scope);put("id",id) },SQLiteDatabase.CONFLICT_IGNORE) }
            db.delete("sync_batch","scope=? AND capture=?",arrayOf(scope,batch.captureId))
            db.setTransactionSuccessful()
        } finally { db.endTransaction() }
    }

    private fun createDiagnostics(db: SQLiteDatabase) {
        db.execSQL("CREATE TABLE diagnostics (id TEXT PRIMARY KEY NOT NULL, nonce BLOB NOT NULL, payload BLOB NOT NULL)")
    }
    private fun count(table:String): Long = readableDatabase.rawQuery("SELECT COUNT(*) FROM $table", null).use {
        check(it.moveToFirst())
        it.getLong(0)
    }

    fun count()=count("fixes")
    private val key: SecretKey by lazy {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = store.getKey(KEY_ALIAS, null)
        if (existing != null) existing as SecretKey
        else {
            check(count() == 0L && count("diagnostics")==0L) { "Existing observations have no key" }
            KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256).build())
            }.generateKey()
        }
    }

    fun append(id: String, json: String)=append("fixes",id,json)
    fun appendDiagnostic(id: String,json:String)=append("diagnostics",id,json)
    private fun append(table:String,id: String, json: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
        val payload = cipher.doFinal(json.toByteArray(Charsets.UTF_8))
        writableDatabase.insertOrThrow(table, null, ContentValues().apply {
            put("id", id)
            put("nonce", cipher.iv)
            put("payload", payload)
        })
    }

    /** Explicit user export only; the database remains encrypted. */
    fun exportJsonLines(writer: Writer) {
        exportTable(writer,"fixes")
        exportTable(writer,"diagnostics")
    }
    fun forEachFix(consumer:(String)->Unit)=readTable("fixes",consumer)
    fun forEachDiagnostic(consumer:(String)->Unit)=readTable("diagnostics",consumer)
    private fun exportTable(writer:Writer,table:String) = readTable(table) { writer.append(it).append('\n') }
    private fun readTable(table:String,consumer:(String)->Unit) {
        readableDatabase.rawQuery("SELECT id, nonce, payload FROM $table ORDER BY rowid", null).use { rows ->
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            while (rows.moveToNext()) {
                cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, rows.getBlob(1)))
                cipher.updateAAD(rows.getString(0).toByteArray(Charsets.UTF_8))
                consumer(String(cipher.doFinal(rows.getBlob(2)), Charsets.UTF_8))
            }
        }
    }

    private companion object { const val KEY_ALIAS = "aloha.footprint.v1" }
}
