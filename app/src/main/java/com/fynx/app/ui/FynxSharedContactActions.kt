package com.fynx.app.ui

import android.content.Intent
import android.net.Uri
import android.provider.ContactsContract
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp

/**
 * Actions available on a shared contact card, matching the expected recipient flow:
 * open the dialer, save the contact, or visit the FYNX profile when one is known.
 */
@Composable
internal fun FynxSharedContactActions(
    displayName: String,
    phone: String,
    username: String,
    onOpenProfile: (String) -> Unit,
    onError: (String) -> Unit
) {
    val context = LocalContext.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (phone.isNotBlank()) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    runCatching {
                        context.startActivity(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", phone, null)))
                    }.onFailure { onError("A dialer app could not open this phone number.") }
                }) { Text("Call") }
                TextButton(onClick = {
                    val saveContact = Intent(Intent.ACTION_INSERT_OR_EDIT)
                        .setType(ContactsContract.Contacts.CONTENT_ITEM_TYPE)
                        .putExtra(ContactsContract.Intents.Insert.NAME, displayName)
                        .putExtra(ContactsContract.Intents.Insert.PHONE, phone)
                    runCatching { context.startActivity(saveContact) }
                        .onFailure { onError("A contacts app could not save this contact.") }
                }) { Text("Save contact") }
            }
        }
        if (username.isNotBlank()) {
            TextButton(
                onClick = { onOpenProfile(username.removePrefix("@").trim()) },
                modifier = Modifier.fillMaxWidth()
            ) {
                Text("View FYNX profile")
            }
        }
    }
}
