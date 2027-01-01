/*
 * This is the source code of AyuGram for Android.
 *
 * We do not and cannot prevent the use of our code,
 * but be respectful and credit the original author.
 *
 * Copyright @Radolyn, 2023
 */

package com.radolyn.ayugram.database.dao;

import androidx.room.Dao;
import androidx.room.Insert;
import androidx.room.Query;
import androidx.room.Transaction;
import com.radolyn.ayugram.database.entities.DeletedMessage;
import com.radolyn.ayugram.database.entities.DeletedMessageFull;
import com.radolyn.ayugram.database.entities.DeletedMessageReaction;

import java.util.List;

@Dao
public interface DeletedMessageDao {
    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId")
    DeletedMessageFull getMessage(long userId, long dialogId, int messageId);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId LIMIT :limit")
    List<DeletedMessageFull> getMessages(long userId, long dialogId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND topicId = :topicId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId LIMIT :limit")
    List<DeletedMessageFull> getTopicMessages(long userId, long dialogId, long topicId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND replyMessageId = :threadMessageId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId LIMIT :limit")
    List<DeletedMessageFull> getThreadMessages(long userId, long dialogId, long threadMessageId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getMessagesDescending(long userId, long dialogId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND topicId = :topicId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getTopicMessagesDescending(long userId, long dialogId, long topicId, long startId, long endId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND replyMessageId = :threadMessageId AND :startId <= messageId AND messageId <= :endId ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getThreadMessagesDescending(long userId, long dialogId, long threadMessageId, long startId, long endId, int limit);

    @Query("SELECT COALESCE(MAX(CASE WHEN date <= :date THEN messageId END), MIN(messageId)) " +
            "FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND (:topicId = 0 OR topicId = :topicId) AND (:threadMessageId = 0 OR replyMessageId = :threadMessageId) " +
            "AND messageId > 0")
    Integer getMessageIdAtDate(long userId, long dialogId, long topicId, long threadMessageId, int date);

    @Query("SELECT COALESCE(MIN(CASE WHEN date <= :date THEN messageId END), MAX(messageId)) " +
            "FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId < 0")
    Integer getEncryptedMessageIdAtDate(long userId, long dialogId, int date);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND groupedId = :groupedId ORDER BY messageId")
    List<DeletedMessageFull> getMessagesGrouped(long userId, long dialogId, long groupedId);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND groupedId IN (:groupedIds) ORDER BY messageId")
    List<DeletedMessageFull> getMessagesGroupedIn(long userId, long dialogId, List<Long> groupedIds);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId")
    List<DeletedMessageFull> getMessagesByDialog(long userId, long dialogId);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getLatestMessages(long userId, long dialogId, int limit);

    @Transaction
    @Query("SELECT t.* FROM deletedmessage t " +
            "JOIN (SELECT dialogId, topicId, MAX(messageId) AS max_messageId FROM deletedmessage WHERE userId = :userId GROUP BY dialogId, topicId) m " +
            "ON t.dialogId = m.dialogId AND t.topicId = m.topicId AND t.messageId = m.max_messageId AND t.userId = :userId")
    List<DeletedMessageFull> getLastMessages(long userId);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId < :before ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getOlderMessagesBefore(long userId, long dialogId, int before, int limit);

    @Transaction
    @Query("SELECT messageId FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    List<Integer> getExistingMessageIds(long userId, long dialogId, List<Integer> messageIds);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    List<DeletedMessageFull> getMessagesByIds(long userId, long dialogId, List<Integer> messageIds);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND text IS NOT NULL AND text != '' AND text LIKE '%' || :query || '%' ESCAPE '\\' " +
            "ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> searchByText(long userId, long dialogId, String query, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND (:topicId = 0 OR topicId = :topicId) " +
            "AND text IS NOT NULL AND text != '' AND text LIKE '%' || :query || '%' ESCAPE '\\' " +
            "ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> searchByTextTopic(long userId, long dialogId, long topicId, String query, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND (:topicId = 0 OR topicId = :topicId) " +
            "AND date BETWEEN :startDate AND :endDate ORDER BY messageId")
    List<DeletedMessageFull> getMessagesByDate(long userId, long dialogId, long topicId, int startDate, int endDate);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND (:topicId = 0 OR topicId = :topicId) AND messageId < :beforeId " +
            "AND (:query = '' OR text LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR mediaPath LIKE '%' || :query || '%' ESCAPE '\\' OR fwdName LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getMessagesForScroll(long userId, long dialogId, long topicId, String query, int beforeId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND (:topicId = 0 OR topicId = :topicId) AND messageId BETWEEN :minId AND :maxId " +
            "AND (:query = '' OR text LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR mediaPath LIKE '%' || :query || '%' ESCAPE '\\' OR fwdName LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY messageId DESC LIMIT :limit")
    List<DeletedMessageFull> getMessagesForScrollDescending(long userId, long dialogId, long topicId, String query, int minId, int maxId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND (:topicId = 0 OR topicId = :topicId) AND messageId BETWEEN :minId AND :maxId " +
            "AND (:query = '' OR text LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR mediaPath LIKE '%' || :query || '%' ESCAPE '\\' OR fwdName LIKE '%' || :query || '%' ESCAPE '\\') " +
            "ORDER BY messageId ASC LIMIT :limit")
    List<DeletedMessageFull> getMessagesForScrollAscending(long userId, long dialogId, long topicId, String query, int minId, int maxId, int limit);

    @Transaction
    @Query("SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND (:topicId = 0 OR topicId = :topicId)")
    List<DeletedMessageFull> getMessagesByDialogTopic(long userId, long dialogId, long topicId);

    @Query("SELECT COUNT(*) FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId " +
            "AND (:topicId = 0 OR topicId = :topicId) " +
            "AND (:query = '' OR text LIKE '%' || :query || '%' ESCAPE '\\' " +
            "OR mediaPath LIKE '%' || :query || '%' ESCAPE '\\' OR fwdName LIKE '%' || :query || '%' ESCAPE '\\')")
    int countByDialogTopic(long userId, long dialogId, long topicId, String query);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND (:topicId = 0 OR topicId = :topicId)")
    void deleteByDialogTopic(long userId, long dialogId, long topicId);

    @Insert
    long insert(DeletedMessage msg);

    @Insert
    void insertReaction(DeletedMessageReaction reaction);

    @Query("SELECT COUNT(*) FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId")
    int countByDialog(long userId, long dialogId);

    @Query("SELECT COUNT(*) FROM deletedmessage")
    int getTotalCount();

    @Query("SELECT EXISTS(SELECT * FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND topicId = :topicId AND messageId = :msgId)")
    boolean exists(long userId, long dialogId, long topicId, int msgId);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId = :msgId")
    void delete(long userId, long dialogId, int msgId);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId")
    void delete(long userId, long dialogId);

    @Query("DELETE FROM deletedmessage WHERE userId = :userId AND dialogId = :dialogId AND messageId IN (:messageIds)")
    void deleteMessages(long userId, long dialogId, List<Integer> messageIds);

    @Query("UPDATE deletedmessage SET mediaPath = :newPath WHERE userId = :userId AND dialogId = :dialogId AND messageId = :messageId AND (mediaPath IS NULL OR mediaPath = '')")
    void updateMediaPathIfEmpty(long userId, long dialogId, int messageId, String newPath);

    @Query("UPDATE deletedmessage SET mediaPath = NULL WHERE mediaPath IN (:mediaPaths)")
    void clearMediaPaths(List<String> mediaPaths);

    @Query("UPDATE deletedmessage SET mediaPath = NULL, documentType = 0 WHERE mediaPath IS NOT NULL")
    void clearAllMediaPaths();

    @Query("SELECT DISTINCT mediaPath FROM deletedmessage WHERE mediaPath IS NOT NULL AND mediaPath != '' AND mediaPath != '/'")
    List<String> getAllMediaPaths();
}
