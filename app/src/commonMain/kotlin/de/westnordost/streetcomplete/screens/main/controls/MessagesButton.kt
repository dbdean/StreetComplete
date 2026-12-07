package de.westnordost.streetcomplete.screens.main.controls

import androidx.compose.foundation.layout.Box
import androidx.compose.material.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.style.TextAlign
import de.westnordost.streetcomplete.ui.common.MessagesIcon
import de.westnordost.streetcomplete.util.logs.Log

@Composable
fun MessagesButton(
    onClick: () -> Unit,
    messagesCount: Int,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier.pointerInput(messagesCount) {
            awaitPointerEventScope {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    if (event.type == PointerEventType.Press || event.type == PointerEventType.Release) {
                        val pos = event.changes.firstOrNull()?.position
                        val consumed = event.changes.any { it.isConsumed }
                        Log.i("MessagesDebug", "MessagesButton pointer ${event.type} pos=$pos consumed=$consumed count=$messagesCount")
                    }
                }
            }
        }
    ) {
        MapButton(onClick = {
            Log.i("MessagesDebug", "MessagesButton clicked (messagesCount=$messagesCount)")
            onClick()
        }) { MessagesIcon() }
        Box(Modifier.align(Alignment.TopEnd)) {
            NotificationBox {
                Text(messagesCount.toString(), textAlign = TextAlign.Center)
            }
        }
    }
}
