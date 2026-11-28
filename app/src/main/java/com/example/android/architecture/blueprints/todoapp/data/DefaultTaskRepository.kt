/*
 * Copyright 2019 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.example.android.architecture.blueprints.todoapp.data

import com.example.android.architecture.blueprints.todoapp.data.source.local.LocalTask
import com.example.android.architecture.blueprints.todoapp.data.source.local.TaskDao
import com.example.android.architecture.blueprints.todoapp.data.source.network.NetworkDataSource
import com.example.android.architecture.blueprints.todoapp.di.ApplicationScope
import com.example.android.architecture.blueprints.todoapp.di.DefaultDispatcher
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Default implementation of [TaskRepository]. Single entry point for managing tasks' data.
 *
 * @param networkDataSource - The network data source
 * @param localDataSource - The local data source
 * @param dispatcher - The dispatcher to be used for long running or complex operations, such as ID
 * generation or mapping many models.
 * @param scope - The coroutine scope used for deferred jobs where the result isn't important, such
 * as sending data to the network.
 */
@Singleton
class DefaultTaskRepository @Inject constructor(
    private val networkDataSource: NetworkDataSource,
    private val localDataSource: TaskDao,
    @DefaultDispatcher private val dispatcher: CoroutineDispatcher,
    @ApplicationScope private val scope: CoroutineScope,
) : TaskRepository {

    private val localMutex = Mutex()
    private val syncMutex = Mutex()

    override suspend fun createTask(title: String, description: String): String {
        // ID creation might be a complex operation so it's executed using the supplied
        // coroutine dispatcher
        val taskId = withContext(dispatcher) {
            UUID.randomUUID().toString()
        }
        val task = Task(
            title = title,
            description = description,
            id = taskId,
        ).toLocal().copy(
            updatedAt = System.currentTimeMillis(),
            isPendingUpload = true,
        )
        localMutex.withLock {
            localDataSource.upsert(task)
        }
        saveTasksToNetwork()
        return taskId
    }

    override suspend fun updateTask(taskId: String, title: String, description: String) {
        localMutex.withLock {
            val task = localDataSource.getById(taskId)
                ?: throw Exception("Task (id $taskId) not found")
            localDataSource.upsert(
                task.copy(
                    title = title,
                    description = description,
                    updatedAt = nextUpdatedAt(task.updatedAt),
                    isPendingUpload = true,
                )
            )
        }
        saveTasksToNetwork()
    }

    override suspend fun getTasks(forceUpdate: Boolean): List<Task> {
        if (forceUpdate) {
            refresh()
        }
        return withContext(dispatcher) {
            localDataSource.getAll().toExternal()
        }
    }

    override fun getTasksStream(): Flow<List<Task>> {
        return localDataSource.observeAll().map { tasks ->
            withContext(dispatcher) {
                tasks.toExternal()
            }
        }
    }

    override suspend fun refreshTask(taskId: String) {
        refresh()
    }

    override fun getTaskStream(taskId: String): Flow<Task?> {
        return localDataSource.observeById(taskId).map { it.toExternal() }
    }

    /**
     * Get a Task with the given ID. Will return null if the task cannot be found.
     *
     * @param taskId - The ID of the task
     * @param forceUpdate - true if the task should be updated from the network data source first.
     */
    override suspend fun getTask(taskId: String, forceUpdate: Boolean): Task? {
        if (forceUpdate) {
            refresh()
        }
        return localDataSource.getById(taskId)?.toExternal()
    }

    override suspend fun completeTask(taskId: String) {
        updateCompleted(taskId, completed = true)
    }

    override suspend fun activateTask(taskId: String) {
        updateCompleted(taskId, completed = false)
    }

    override suspend fun clearCompletedTasks() {
        val changed = localMutex.withLock {
            val completedTasks = localDataSource.getAll().filter(LocalTask::isCompleted)
            if (completedTasks.isEmpty()) {
                return@withLock false
            }
            localDataSource.markCompletedDeleted(updatedAtAfter(completedTasks)) > 0
        }
        if (changed) {
            saveTasksToNetwork()
        }
    }

    override suspend fun deleteAllTasks() {
        val changed = localMutex.withLock {
            val tasks = localDataSource.getAll()
            if (tasks.isEmpty()) {
                return@withLock false
            }
            localDataSource.markAllDeleted(updatedAtAfter(tasks)) > 0
        }
        if (changed) {
            saveTasksToNetwork()
        }
    }

    override suspend fun deleteTask(taskId: String) {
        val changed = localMutex.withLock {
            val task = localDataSource.getByIdIncludingDeleted(taskId)
                ?: return@withLock false
            if (task.isDeleted) {
                return@withLock false
            }
            localDataSource.markDeleted(taskId, nextUpdatedAt(task.updatedAt)) > 0
        }
        if (changed) {
            saveTasksToNetwork()
        }
    }

    /**
     * The following methods load tasks from (refresh), and save tasks to, the network.
     *
     * A production app would likely move this work to WorkManager and use a server-provided
     * change feed. See https://developer.android.com/topic/architecture/data-layer/offline-first
     * for more efficient and robust synchronisation strategies.
     *
     * Note that the refresh operation is a suspend function (forces callers to wait) and the save
     * operation is not. It returns immediately so callers don't have to wait.
     */

    /**
     * Pull tasks from the network and merge them into the local data source by id.
     *
     * The local table is intentionally not recreated. Changes made while the network request is
     * in flight are preserved, and local-only records are marked for upload. A remote tombstone
     * only removes a local record when the tombstone is newer.
     */
    override suspend fun refresh() {
        val remoteTasks = withContext(dispatcher) {
            networkDataSource.loadTasks().toLocal()
        }

        val hasPendingUploads = localMutex.withLock {
            val localTasks = localDataSource.getAllIncludingDeleted()
            val mergeResult = mergeTasks(localTasks, remoteTasks)
            for (taskId in mergeResult.idsToDelete) {
                localDataSource.deleteById(taskId)
            }
            if (mergeResult.tasksToUpsert.isNotEmpty()) {
                localDataSource.upsertAll(mergeResult.tasksToUpsert)
            }
            localDataSource.getAllIncludingDeleted().any(LocalTask::isPendingUpload)
        }

        if (hasPendingUploads) {
            saveTasksToNetwork()
        }
    }

    /**
     * Send the tasks from the local data source to the network data source
     *
     * Returns immediately after launching the job. Real apps may want to suspend here until the
     * operation is complete or (better) use WorkManager to schedule this work. Both approaches
     * should provide a mechanism for failures to be communicated back to the user so that
     * they are aware that their data isn't being backed up.
     */
    private fun saveTasksToNetwork() {
        scope.launch {
            syncTasksToNetwork()
        }
    }

    private suspend fun syncTasksToNetwork() {
        syncMutex.withLock {
            try {
                val localTasks = localMutex.withLock {
                    localDataSource.getAllIncludingDeleted()
                }
                val networkTasks = withContext(dispatcher) {
                    localTasks.toNetwork()
                }
                networkDataSource.saveTasks(networkTasks)
                localMutex.withLock {
                    for (task in localTasks) {
                        localDataSource.markUploaded(task.id, task.updatedAt)
                    }
                }
            } catch (e: Exception) {
                // In a real app you'd handle the exception e.g. by exposing a `networkStatus` flow
                // to an app level UI state holder which could then display a Toast message.
            }
        }
    }

    private suspend fun updateCompleted(taskId: String, completed: Boolean) {
        val changed = localMutex.withLock {
            val task = localDataSource.getById(taskId) ?: return@withLock false
            localDataSource.updateCompleted(
                taskId = taskId,
                completed = completed,
                updatedAt = nextUpdatedAt(task.updatedAt),
            ) > 0
        }
        if (changed) {
            saveTasksToNetwork()
        }
    }

    private fun nextUpdatedAt(previousUpdatedAt: Long): Long =
        maxOf(System.currentTimeMillis(), previousUpdatedAt + 1)

    private fun updatedAtAfter(tasks: List<LocalTask>): Long =
        maxOf(
            System.currentTimeMillis(),
            (tasks.maxOfOrNull(LocalTask::updatedAt) ?: 0L) + 1,
        )
}
