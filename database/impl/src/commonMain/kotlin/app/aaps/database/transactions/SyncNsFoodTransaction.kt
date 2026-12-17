package app.aaps.database.transactions

import app.aaps.database.entities.Food

/**
 * Sync the Foods from NS
 */
class SyncNsFoodTransaction(
    private val foods: List<Food>,
    private val deletedIds: List<String> = emptyList(),
    private val lastUploadedId: Long = Long.MAX_VALUE
) : Transaction<SyncNsFoodTransaction.TransactionResult>() {

    override suspend fun run(): TransactionResult {
        val result = TransactionResult()
        val dao = database.foodDao
        val deletions = deletedIds.toSet() + foods.filterNot { it.isValid }.mapNotNull { it.interfaceIDs.nightscoutId }
        for (id in deletions) {
            val current = dao.findByNSId(id) ?: continue
            if (current.isValid) {
                current.isValid = false
                dao.update(current)
                result.invalidated.add(current)
            }
        }
        for (food in foods) {
            val id = food.interfaceIDs.nightscoutId ?: continue
            if (!food.isValid || id in deletions) continue
            val current = dao.findByNSId(id)
            if (current == null) {
                dao.insertNewEntry(food)
                result.inserted.add(food)
            } else if (current.isValid && !current.contentEqualsTo(food) && !dao.hasPendingChange(current.id, lastUploadedId)) {
                current.copyFrom(food)
                // Keep remote edits out of the local upload history.
                dao.update(current)
                result.updated.add(current)
            }
        }
        return result
    }

    class TransactionResult {

        val updated = mutableListOf<Food>()
        val inserted = mutableListOf<Food>()
        val invalidated = mutableListOf<Food>()
    }
}