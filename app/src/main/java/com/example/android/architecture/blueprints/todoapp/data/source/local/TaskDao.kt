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

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

/**
 * Data Access Object for the task table.
 */
@Dao
interface TaskDao {

    /**
     * Observes list of tasks.
     *
     * @return all tasks.
     */
    @Query("SELECT * FROM task WHERE isDeleted = 0")
    fun observeAll(): Flow<List<LocalTask>>

    /**
     * Observes a single task.
     *
     * @param taskId the task id.
     * @return the task with taskId.
     */
    @Query("SELECT * FROM task WHERE id = :taskId AND isDeleted = 0")
    fun observeById(taskId: String): Flow<LocalTask>

    /**
     * Select all tasks from the tasks table.
     *
     * @return all tasks.
     */
    @Query("SELECT * FROM task WHERE isDeleted = 0")
    suspend fun getAll(): List<LocalTask>

    /**
     * Select all tasks, including tombstones that still need to be uploaded.
     */
    @Query("SELECT * FROM task")
    suspend fun getAllIncludingDeleted(): List<LocalTask>

    /**
     * Select a task by id.
     *
     * @param taskId the task id.
     * @return the task with taskId.
     */
    @Query("SELECT * FROM task WHERE id = :taskId AND isDeleted = 0")
    suspend fun getById(taskId: String): LocalTask?

    /**
     * Select a task by id, including a tombstone that still needs to be uploaded.
     */
    @Query("SELECT * FROM task WHERE id = :taskId")
    suspend fun getByIdIncludingDeleted(taskId: String): LocalTask?

    /**
     * Insert or update a task in the database. If a task already exists, replace it.
     *
     * @param task the task to be inserted or updated.
     */
    @Upsert
    suspend fun upsert(task: LocalTask)

    /**
     * Insert or update tasks in the database. If a task already exists, replace it.
     *
     * @param tasks the tasks to be inserted or updated.
     */
    @Upsert
    suspend fun upsertAll(tasks: List<LocalTask>)

    /**
     * Update the complete status of a task
     *
     * @param taskId id of the task
     * @param completed status to be updated
     */
    @Query(
        """
        UPDATE task
        SET isCompleted = :completed, updatedAt = :updatedAt, isPendingUpload = 1
        WHERE id = :taskId AND isDeleted = 0
        """
    )
    suspend fun updateCompleted(taskId: String, completed: Boolean, updatedAt: Long): Int

    /**
     * Keep a tombstone locally until it can be uploaded to the network.
     */
    @Query(
        """
        UPDATE task
        SET isDeleted = 1, updatedAt = :updatedAt, isPendingUpload = 1
        WHERE id = :taskId AND isDeleted = 0
        """
    )
    suspend fun markDeleted(taskId: String, updatedAt: Long): Int

    /**
     * Mark every visible task as deleted and pending upload.
     */
    @Query(
        """
        UPDATE task
        SET isDeleted = 1, updatedAt = :updatedAt, isPendingUpload = 1
        WHERE isDeleted = 0
        """
    )
    suspend fun markAllDeleted(updatedAt: Long): Int

    /**
     * Mark all completed tasks as deleted and pending upload.
     */
    @Query(
        """
        UPDATE task
        SET isDeleted = 1, updatedAt = :updatedAt, isPendingUpload = 1
        WHERE isCompleted = 1 AND isDeleted = 0
        """
    )
    suspend fun markCompletedDeleted(updatedAt: Long): Int

    /**
     * Acknowledge a successful upload only if the record was not modified after the snapshot.
     */
    @Query(
        """
        UPDATE task
        SET isPendingUpload = 0
        WHERE id = :taskId AND updatedAt = :updatedAt
        """
    )
    suspend fun markUploaded(taskId: String, updatedAt: Long)

    /**
     * Delete a task by id.
     *
     * @return the number of tasks deleted. This should always be 1.
     */
    @Query("DELETE FROM task WHERE id = :taskId")
    suspend fun deleteById(taskId: String): Int

    /**
     * Delete all tasks.
     */
    @Query("DELETE FROM task")
    suspend fun deleteAll()

    /**
     * Delete all completed tasks from the table.
     *
     * @return the number of tasks deleted.
     */
    @Query("DELETE FROM task WHERE isCompleted = 1")
    suspend fun deleteCompleted(): Int
}
