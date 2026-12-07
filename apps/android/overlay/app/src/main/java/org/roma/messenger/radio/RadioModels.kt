// SPDX-License-Identifier: GPL-3.0-or-later
package org.roma.messenger.radio

import okio.ByteString.Companion.encodeUtf8
import org.meshtastic.proto.Data
import org.meshtastic.proto.MeshPacket
import org.meshtastic.proto.PortNum
import org.meshtastic.proto.ToRadio

data class RadioMessage(
    val id: String, val packetID: Int, val from: Int, val to: Int, val channel: Int,
    val text: String, val time: Long, val outgoing: Boolean, val status: String, val unread: Boolean,
    val batch: String? = null, val protection: String? = null,
) {
    val thread: String get() = if (to == -1) "c:$channel" else "n:${if (outgoing) to else from}"
}
data class RadioNode(val number: Int, val name: String)
data class RadioThread(val id: String, val name: String, val last: RadioMessage, val unread: Boolean)
object RadioCodec {
    const val TEXT_LIMIT = 200
    fun config(id: Int): ByteArray = ToRadio.build { want_config_id = id }.encode()
    fun text(text: String, to: Int, channel: Int, id: Int, hopLimit: Int = 3): ByteArray {
        require(text.isNotBlank() && text.encodeToByteArray().size <= TEXT_LIMIT && channel in 0..7 && id != 0 && hopLimit in 0..7)
        val data = Data.build { portnum = PortNum.TEXT_MESSAGE_APP; payload = text.encodeUtf8() }
        return ToRadio.build {
            packet = MeshPacket.build {
                this.to = to; this.channel = channel; this.id = id; decoded = data
                hop_limit = hopLimit; want_ack = to != -1; pki_encrypted = to != -1; priority = MeshPacket.Priority.RELIABLE
            }
        }.encode()
    }
}
