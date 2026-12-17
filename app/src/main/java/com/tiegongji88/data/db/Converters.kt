package com.tiegongji88.data.db

import androidx.room.TypeConverter
import com.tiegongji88.data.model.TxnKind
import com.tiegongji88.data.model.TxnSource

class Converters {
    @TypeConverter fun kindToString(kind: TxnKind): String = kind.name
    @TypeConverter fun stringToKind(value: String): TxnKind = TxnKind.valueOf(value)

    @TypeConverter fun sourceToString(source: TxnSource): String = source.name
    @TypeConverter fun stringToSource(value: String): TxnSource = TxnSource.valueOf(value)
}