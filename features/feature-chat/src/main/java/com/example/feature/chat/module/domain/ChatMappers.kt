package com.example.feature.chat.module.domain

import com.example.feature.chat.model.domain.ChatMessage
import com.example.feature.chat.model.domain.ChatRoom
import com.example.feature.chat.model.domain.MessageStatus
import com.example.feature.chat.model.domain.RoomSummary
import com.example.feature.chat.model.local.ChatMessageEntity
import com.example.feature.chat.model.local.ChatRoomEntity
import com.example.feature.chat.model.local.ChatRoomWithUnread
import com.example.feature.chat.model.network.RoomDto
import com.example.feature.chat.model.network.ServerFrame

fun ChatRoomWithUnread.toDomain() = room.toDomain(unreadCount)

fun ChatRoomEntity.toDomain(unreadCount: Int = 0) = ChatRoom(
    roomId = roomId,
    roomName = roomName,
    lastMessagePreview = lastMessagePreview,
    activityAt = lastMessageAt ?: joinedAt,
    unreadCount = unreadCount,
    pending = pending,
)

fun ChatRoomEntity.toSummary() = RoomSummary(roomId = roomId, roomName = roomName)

fun ChatMessageEntity.toDomain() = ChatMessage(
    id = id,
    roomId = roomId,
    senderId = senderId,
    senderName = senderName,
    text = text,
    sentAt = sentAt,
    isMine = isMine,
    status = status,
    senderDeleted = senderDeleted,
)

fun RoomDto.toSummary() = RoomSummary(roomId = roomId, roomName = roomName)

fun RoomSummary.toDto() = RoomDto(roomId = roomId, roomName = roomName)

fun ChatRoomEntity.toDto() = RoomDto(roomId = roomId, roomName = roomName)

fun ServerFrame.Msg.toEntity(myUserId: String) = ChatMessageEntity(
    id = id,
    roomId = roomId,
    senderId = senderId,
    senderName = senderName,
    text = text,
    sentAt = sentAt,
    isMine = senderId == myUserId,
    status = MessageStatus.SENT,
    seq = seq,
    senderDeleted = senderDeleted,
)
