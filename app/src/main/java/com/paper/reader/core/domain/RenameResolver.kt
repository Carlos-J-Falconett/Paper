package com.paper.reader.core.domain

import com.paper.reader.core.model.ChapterModel
import com.paper.reader.core.model.ServerItemModel

sealed interface RenameAction {
    /**
     * Relink [chapter] to [targetItem] (moving file from [oldStoragePath] to [newStoragePath]).
     */
    data class RelinkAndMove(
        val chapter: ChapterModel,
        val targetItem: ServerItemModel,
        val oldStoragePath: String?,
        val newStoragePath: String
    ) : RenameAction

    /**
     * [chapter] resolved to [targetItem], which is ALREADY downloaded as [existingTargetChapter].
     * Keep [winnerChapter] (the more recently opened one) linked to [targetItem], and remove [loserChapter].
     */
    data class MergeCollision(
        val targetItem: ServerItemModel,
        val winnerChapter: ChapterModel,
        val loserChapter: ChapterModel,
        val targetStoragePath: String
    ) : RenameAction
}

/**
 * Pure domain resolver for organizer `renamed_to` chains and hand-rename metadata fallback
 * (03-server-integration.md §11).
 *
 * Invariants:
 * - Multi-hop `renamed_to` chains are followed with cycle detection so loops cannot hang.
 * - Hand rename matches a non-deleted, unlinked item with the same `series_id`, `number`, and `volume`.
 * - Collision with an already-downloaded target keeps one copy with the more recently opened progress.
 * - Plain deletion (no rename target) produces NO action and NEVER deletes local phone files.
 */
object RenameResolver {

    fun computeActions(
        downloadedChapters: List<ChapterModel>,
        allServerItems: List<ServerItemModel>
    ): List<RenameAction> {
        val itemsById = allServerItems.associateBy { it.id }
        val nonDeletedItems = allServerItems.filter { !it.deleted }
        val actions = mutableListOf<RenameAction>()

        // Track chapters currently linked to each remote_id (mutated as we plan actions)
        val linkedByRemoteId = downloadedChapters
            .filter { it.remoteId != null }
            .associateBy { it.remoteId!! }
            .toMutableMap()

        // Track IDs that have already been planned for removal as collision losers
        val consumedChapterIds = mutableSetOf<String>()

        for (chapter in downloadedChapters) {
            if (chapter.id in consumedChapterIds) continue
            val currentRemoteId = chapter.remoteId ?: continue
            val currentItem = itemsById[currentRemoteId] ?: continue
            if (!currentItem.deleted) continue

            // 1. Follow organizer renamed_to chain with visited-set loop guard
            val chainTarget = resolveRenameChain(currentItem, itemsById)

            // 2. Fallback to hand rename when old item is deleted without renamed_to
            val resolvedTarget = chainTarget ?: if (currentItem.renamedTo.isNullOrBlank()) {
                findHandRenameCandidate(
                    oldItem = currentItem,
                    nonDeletedItems = nonDeletedItems,
                    alreadyLinkedRemoteIds = linkedByRemoteId.keys
                )
            } else {
                null
            }

            if (resolvedTarget == null || resolvedTarget.id == currentRemoteId) {
                // Plain deletion: never delete local chapter or phone file
                continue
            }

            val existingTargetChapter = linkedByRemoteId[resolvedTarget.id]
            val targetStoragePath = resolvedTarget.localRelativeStoragePath

            if (existingTargetChapter != null && existingTargetChapter.id != chapter.id) {
                // Collision: keep progress of the more recently opened chapter
                val chapterOpened = chapter.lastOpenedEpochMillis ?: Long.MIN_VALUE
                val existingOpened = existingTargetChapter.lastOpenedEpochMillis ?: Long.MIN_VALUE
                val (winner, loser) = if (chapterOpened > existingOpened) {
                    chapter to existingTargetChapter
                } else {
                    existingTargetChapter to chapter
                }
                actions.add(
                    RenameAction.MergeCollision(
                        targetItem = resolvedTarget,
                        winnerChapter = winner,
                        loserChapter = loser,
                        targetStoragePath = targetStoragePath
                    )
                )
                consumedChapterIds.add(loser.id)
                linkedByRemoteId.remove(currentRemoteId)
                linkedByRemoteId[resolvedTarget.id] = winner
            } else {
                actions.add(
                    RenameAction.RelinkAndMove(
                        chapter = chapter,
                        targetItem = resolvedTarget,
                        oldStoragePath = chapter.storagePath,
                        newStoragePath = targetStoragePath
                    )
                )
                linkedByRemoteId.remove(currentRemoteId)
                linkedByRemoteId[resolvedTarget.id] = chapter.copy(
                    remoteId = resolvedTarget.id,
                    storagePath = targetStoragePath
                )
            }
        }

        return actions
    }

    internal fun resolveRenameChain(
        startItem: ServerItemModel,
        itemsById: Map<String, ServerItemModel>
    ): ServerItemModel? {
        val visited = mutableSetOf(startItem.id)
        var current = startItem
        while (current.deleted) {
            val nextId = current.renamedTo?.takeIf { it.isNotBlank() } ?: return null
            if (!visited.add(nextId)) {
                // Cycle detected — bail safely without hanging
                return null
            }
            val nextItem = itemsById[nextId] ?: return null
            current = nextItem
        }
        return if (current.id != startItem.id && !current.deleted) current else null
    }

    internal fun findHandRenameCandidate(
        oldItem: ServerItemModel,
        nonDeletedItems: List<ServerItemModel>,
        alreadyLinkedRemoteIds: Set<String>
    ): ServerItemModel? {
        val seriesId = oldItem.seriesId ?: return null
        val number = oldItem.number ?: return null
        val volume = oldItem.volume
        val candidates = nonDeletedItems.filter { candidate ->
            candidate.id != oldItem.id &&
                candidate.id !in alreadyLinkedRemoteIds &&
                candidate.library == oldItem.library &&
                candidate.seriesId == seriesId &&
                candidate.number == number &&
                candidate.volume == volume
        }
        return candidates.singleOrNull()
    }
}
