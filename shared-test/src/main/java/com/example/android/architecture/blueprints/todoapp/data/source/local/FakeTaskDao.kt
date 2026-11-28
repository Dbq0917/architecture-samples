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

package com.example.android.architecture.blueprints.todoapp.data.source.local

import kotlinx.coroutines.flow.Flow

class FakeTaskDao(initialTasks: List<LocalTask>? = emptyList()) : TaskDao {

    private var _tasks: MutableMap<String, LocalTask>? = null

    var tasks: List<LocalTask>?
        get() = _tasks?.values?.toList()
        set(newTasks) {
            _tasks = newTasks?.associateBy { it.id }?.toMutableMap()
        }

    init {
        tasks = initialTasks
    }

    override suspend fun getAll() = tasks?.filter { !it.isDeleted }
        ?: throw Exception("Task list is null")

    override suspend fun getAllIncludingDeleted() =
        tasks ?: throw Exception("Task list is null")

    override suspend fun getById(taskId: String): LocalTask? =
        _tasks?.get(taskId)?.takeUnless { it.isDeleted }

    override suspend fun getByIdIncludingDeleted(taskId: String): LocalTask? =
        _tasks?.get(taskId)

    override suspend fun upsertAll(tasks: List<LocalTask>) {
        _tasks?.putAll(tasks.associateBy { it.id })
    }

    override suspend fun upsert(task: LocalTask) {
        _tasks?.put(task.id, task)
    }

    override suspend fun updateCompleted(
        taskId: String,
        completed: Boolean,
        updatedAt: Long,
    ): Int {
        val task = _tasks?.get(taskId)?.takeUnless { it.isDeleted } ?: return 0
        task.isCompleted = completed
        task.updatedAt = updatedAt
        task.isPendingUpload = true
        return 1
    }

    override suspend fun markDeleted(taskId: String, updatedAt: Long): Int {
        val task = _tasks?.get(taskId)?.takeUnless { it.isDeleted } ?: return 0
        task.isDeleted = true
        task.updatedAt = updatedAt
        task.isPendingUpload = true
        return 1
    }

    override suspend fun markAllDeleted(updatedAt: Long): Int {
        var count = 0
        _tasks?.values?.forEach { task ->
            if (!task.isDeleted) {
                task.isDeleted = true
                task.updatedAt = updatedAt
                task.isPendingUpload = true
                count++
            }
        }
        return count
    }

    override suspend fun markCompletedDeleted(updatedAt: Long): Int {
        var count = 0
        _tasks?.values?.forEach { task ->
            if (task.isCompleted && !task.isDeleted) {
                task.isDeleted = true
                task.updatedAt = updatedAt
                task.isPendingUpload = true
                count++
            }
        }
        return count
    }

    override suspend fun markUploaded(taskId: String, updatedAt: Long) {
        _tasks?.get(taskId)
            ?.takeIf { it.updatedAt == updatedAt }
            ?.isPendingUpload = false
    }

    override suspend fun deleteAll() {
        _tasks?.clear()
    }

    override suspend fun deleteById(taskId: String): Int {
        return if (_tasks?.remove(taskId) == null) {
            0
        } else {
            1
        }
    }

    override suspend fun deleteCompleted(): Int {
        _tasks?.apply {
            val originalSize = size
            entries.removeIf { it.value.isCompleted }
            return originalSize - size
        }
        return 0
    }

    override fun observeAll(): Flow<List<LocalTask>> {
        TODO("Not implemented")
    }

    override fun observeById(taskId: String): Flow<LocalTask> {
        TODO("Not implemented")
    }
}
