package com.tiegongji.data.repo

import com.tiegongji.data.db.CategoryDao
import com.tiegongji.data.db.MerchantDictDao
import com.tiegongji.domain.model.Category
import com.tiegongji.domain.model.Direction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class CategoryRepository(
    private val dao: CategoryDao,
    private val dictDao: MerchantDictDao,
) {
    suspend fun all(): List<Category> = withContext(Dispatchers.IO) { dao.listAll() }

    suspend fun byKind(kind: Direction): List<Category> =
        withContext(Dispatchers.IO) { dao.listByKind(kind) }

    suspend fun add(name: String, kind: Direction): Boolean = withContext(Dispatchers.IO) {
        val sort = (dao.listByKind(kind).maxOfOrNull { it.sort } ?: 0) + 10
        dao.add(name, kind, sort)
    }

    suspend fun learnedMerchants(): List<Pair<String, String>> =
        withContext(Dispatchers.IO) { dictDao.allPairs() }
}
