package com.fynx.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale

/**
 * Server/local-message states are passed explicitly by the active conversation screen.
 *
 * In particular, [SENT] is not inferred from a missing delivery receipt: a screen must
 * only select it after its existing send contract has confirmed that state.
 */
enum class FynxMessageDeliveryState(
    val glyph: String,
    val accessibilityLabel: String
) {
    PENDING("◷", "Pending"),
    SENDING("…", "Sending"),
    SENT("✓", "Sent"),
    DELIVERED("✓✓", "Delivered"),
    READ("✓✓", "Read"),
    FAILED("!", "Failed to send")
}

/**
 * Compact inline timestamp/status cluster shared by private and group message bubbles.
 *
 * The caller owns the actual state mapping and palette so this component cannot turn an
 * unconfirmed local message into a delivered/read receipt. A null delivery state is used
 * for incoming messages and group messages without an applicable outgoing receipt.
 */
@Composable
fun FynxConversationMessageMetadata(
    timestamp: String,
    deliveryState: FynxMessageDeliveryState? = null,
    modifier: Modifier = Modifier,
    timestampColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    deliveryColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    readColor: Color = MaterialTheme.colorScheme.primary,
    failedColor: Color = MaterialTheme.colorScheme.error
) {
    val accessibilityText = listOfNotNull(
        timestamp.takeIf { it.isNotBlank() },
        deliveryState?.accessibilityLabel
    ).joinToString(", ")

    Row(
        modifier = modifier.semantics(mergeDescendants = true) {
            contentDescription = accessibilityText
        },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        if (timestamp.isNotBlank()) {
            Text(
                text = timestamp,
                style = MaterialTheme.typography.labelSmall,
                color = timestampColor,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
        deliveryState?.let { state ->
            val stateColor = when (state) {
                FynxMessageDeliveryState.READ -> readColor
                FynxMessageDeliveryState.FAILED -> failedColor
                else -> deliveryColor
            }
            Text(
                text = state.glyph,
                style = MaterialTheme.typography.labelSmall,
                fontWeight = FontWeight.SemiBold,
                color = stateColor,
                maxLines = 1,
                modifier = Modifier.clearAndSetSemantics {}
            )
        }
    }
}

/**
 * Returns true when a group bubble should render its sender identity/avatar.
 *
 * Only immediately adjacent messages from the same identifiable sender are grouped.
 * The default five-minute window follows a common chat grouping pattern; callers can
 * override it for a product-specific grouping interval. Missing sender identity,
 * reversed timestamps, and messages outside the window fail open and show the identity.
 */
/**
 * Maps only message-local evidence to a receipt state. An offline outbox item remains
 * pending until a server-backed message replaces it; missing receipts never become
 * Delivered or Read.
 */
fun ChatMessage.fynxDeliveryState(): FynxMessageDeliveryState? {
    if (!fromMe) return null
    // A real participant read receipt always wins over an older cached local "sent" state.
    if (read || readBy.isNotEmpty()) return FynxMessageDeliveryState.READ
    return when (messagePayload["deliveryState"]) {
        "pending" -> FynxMessageDeliveryState.PENDING
        "sending" -> FynxMessageDeliveryState.SENDING
        "failed" -> FynxMessageDeliveryState.FAILED
        "sent" -> FynxMessageDeliveryState.SENT
        "delivered" -> FynxMessageDeliveryState.DELIVERED
        "read" -> FynxMessageDeliveryState.READ
        else -> when {
            id.startsWith("offline-") || messagePayload["pendingLocalUpload"] == "true" -> FynxMessageDeliveryState.PENDING
            delivered -> FynxMessageDeliveryState.DELIVERED
            else -> FynxMessageDeliveryState.PENDING
        }
    }
}

/** Identify one unambiguous local pending row replaced by a server-returned message. */
fun findFynxAcknowledgedPendingMessageId(
    previousMessages: List<ChatMessage>,
    acknowledgedMessage: ChatMessage,
    currentMessageIds: Set<String>,
    reconciliationWindowMillis: Long = 120_000L
): String? {
    if (!acknowledgedMessage.fromMe || reconciliationWindowMillis < 0L || acknowledgedMessage.timestamp <= 0L) return null
    if (acknowledgedMessage.text.isBlank() && acknowledgedMessage.attachmentType.isNullOrBlank()) return null
    val candidates = previousMessages.filter { pending ->
        pending.id !in currentMessageIds && pending.id != acknowledgedMessage.id &&
            pending.fromMe && !pending.delivered && !pending.read && pending.timestamp > 0L &&
            pending.text.trim() == acknowledgedMessage.text.trim() &&
            pending.attachmentType == acknowledgedMessage.attachmentType &&
            pending.messageType == acknowledgedMessage.messageType &&
            pending.replyToId == acknowledgedMessage.replyToId &&
            kotlin.math.abs(pending.timestamp - acknowledgedMessage.timestamp) <= reconciliationWindowMillis
    }
    return candidates.singleOrNull()?.id
}

fun shouldShowGroupSenderHeader(
    previous: ChatMessage?,
    current: ChatMessage,
    groupingWindowMillis: Long = DEFAULT_GROUP_SENDER_WINDOW_MILLIS
): Boolean {
    if (previous == null || groupingWindowMillis < 0L) return true

    val elapsed = current.timestamp - previous.timestamp
    if (elapsed < 0L || elapsed > groupingWindowMillis) return true

    val previousSender = groupSenderIdentity(previous) ?: return true
    val currentSender = groupSenderIdentity(current) ?: return true
    return previousSender != currentSender
}

private fun groupSenderIdentity(message: ChatMessage): String? {
    if (message.fromMe) return "self"

    val username = message.senderUsername
        ?.trim()
        ?.removePrefix("@")
        ?.takeIf { it.isNotBlank() }
        ?.lowercase(Locale.ROOT)
    if (username != null) return "username:$username"

    return null
}

private const val DEFAULT_GROUP_SENDER_WINDOW_MILLIS = 5 * 60 * 1000L
