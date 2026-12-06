package com.tiegongji.data.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * 数据库入口。WAL + 外键。迁移策略：个人自用数据比便利更贵，
 * 以后加表/加列必须写 onUpgrade，禁止 destructive migration。
 */
class TjDb(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, Schema.VERSION) {

    init {
        setWriteAheadLoggingEnabled(true)
    }

    override fun onConfigure(db: SQLiteDatabase) {
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onCreate(db: SQLiteDatabase) {
        Schema.create(db)
        Schema.seed(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // v1 尚无升级路径；后续版本在此追加 ALTER TABLE
    }

    companion object {
        const val DB_NAME = "tj.db"
    }
}
