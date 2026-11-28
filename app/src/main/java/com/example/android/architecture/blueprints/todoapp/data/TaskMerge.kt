package com.example.android.architecture.blueprints.todoapp.data

import com.example.android.architecture.blueprints.todoapp.data.source.local.LocalTask

/**
 * Changes produced by merging the remote task list into the local one.
 *
 * Existing local rows are never rebuilt: only changed rows are upserted and rows that the remote
 * side has deleted with a newer tombstone are removed.
 */
internal data class TaskMergeResult(
    val tasksToUpsert: List<LocalTask>,
    val idsToDelete: List<String>,
)

/**
 * Merge local and remote tasks by id.
 *
 * - Local-only tasks are kept and marked for upload. A missing remote task is not proof of a
 *   deletion; only a remote tombstone is.
 * - When both sides have a task, the newest [LocalTask.updatedAt] wins. Pending local changes
 *   also win ties so unsynchronized edits are not lost.
 * - A newer remote tombstone removes the local row.
 */
internal fun mergeTasks(
    localTasks: List<LocalTask>,
    remoteTasks: List<LocalTask>,
): TaskMergeResult {
    val remoteById = remoteTasks.associateBy(LocalTask::id)
    val localById = localTasks.associateBy(LocalTask::id)
    val tasksToUpsert = mutableListOf<LocalTask>()
    val idsToDelete = mutableListOf<String>()

    for (localTask in localTasks) {
        val remoteTask = remoteById[localTask.id]
        if (remoteTask == null) {
            tasksToUpsert.addIfChanged(
                original = localTask,
                updated = localTask.copy(isPendingUpload = true),
            )
            continue
        }

        when {
            remoteTask.updatedAt > localTask.updatedAt -> {
                if (remoteTask.isDeleted) {
                    idsToDelete += localTask.id
                } else {
                    tasksToUpsert.addIfChanged(
                        original = localTask,
                        updated = remoteTask.copy(isPendingUpload = false),
                    )
                }
            }

            localTask.isPendingUpload -> {
                tasksToUpsert.addIfChanged(
                    original = localTask,
                    updated = localTask.copy(isPendingUpload = true),
                )
            }

            localTask.updatedAt > remoteTask.updatedAt -> {
                tasksToUpsert.addIfChanged(
                    original = localTask,
                    updated = localTask.copy(isPendingUpload = true),
                )
            }

            else -> {
                tasksToUpsert.addIfChanged(
                    original = localTask,
                    updated = remoteTask.copy(isPendingUpload = false),
                )
            }
        }
    }

    for (remoteTask in remoteTasks) {
        if (remoteTask.id in localById || remoteTask.isDeleted) {
            continue
        }
        tasksToUpsert.addIfChanged(
            original = null,
            updated = remoteTask.copy(isPendingUpload = false),
        )
    }

    return TaskMergeResult(
        tasksToUpsert = tasksToUpsert.distinctBy(LocalTask::id),
        idsToDelete = idsToDelete,
    )
}

private fun MutableList<LocalTask>.addIfChanged(
    original: LocalTask?,
    updated: LocalTask,
) {
    if (original == updated) {
        return
    }
    val index = indexOfFirst { it.id == updated.id }
    if (index == -1) {
        add(updated)
    } else if (this[index] != updated) {
        this[index] = updated
    }
}
