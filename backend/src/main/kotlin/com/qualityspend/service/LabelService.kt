package com.qualityspend.service

import com.qualityspend.badRequest
import com.qualityspend.db.Db
import com.qualityspend.db.uuid
import com.qualityspend.shared.api.LabelDto
import java.util.UUID

class LabelService(private val db: Db) {

    suspend fun list(userId: UUID): List<LabelDto> = db.tx {
        query("SELECT id, name FROM labels WHERE user_id = ? ORDER BY lower(name)", userId) {
            LabelDto(it.uuid("id").toString(), it.getString("name"))
        }
    }

    suspend fun create(userId: UUID, rawName: String): LabelDto {
        val name = rawName.trim().replace(Regex("\\s+"), " ")
        if (name.isEmpty() || name.length > 40) throw badRequest("Label name must be 1–40 characters")
        return db.tx {
            uniqueName {
                one("INSERT INTO labels (user_id, name) VALUES (?, ?) RETURNING id", userId, name) {
                    LabelDto(it.uuid("id").toString(), name)
                }!!
            }
        }
    }

    /** Deleting a label removes it from every transaction and rule that used it. */
    suspend fun delete(userId: UUID, id: UUID) = db.tx {
        requireOwned(Owned.LABEL, id, userId)
        update("DELETE FROM labels WHERE id = ?", id)
    }
}
