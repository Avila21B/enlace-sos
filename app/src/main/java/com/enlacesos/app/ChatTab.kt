package com.enlacesos.app

import android.content.res.ColorStateList
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView

/** Pestaña de chat grupal familiar. */
class ChatTab(private val act: MainActivity, root: View) : Hub.Listener {
    private val list: RecyclerView = root.findViewById(R.id.chatList)
    private val empty: TextView = root.findViewById(R.id.chatEmpty)
    private val peers: TextView = root.findViewById(R.id.chatPeers)
    private val input: EditText = root.findViewById(R.id.chatInput)
    private val adapter = MsgAdapter()

    init {
        list.layoutManager = LinearLayoutManager(act).apply { stackFromEnd = true }
        list.adapter = adapter
        root.findViewById<ImageButton>(R.id.btnSend).setOnClickListener {
            val t = input.text.toString().trim()
            if (t.isEmpty()) return@setOnClickListener
            Hub.send(Hub.newMsg(MsgType.TEXT, t))
            input.setText("")
            if (Hub.connectedPeers().isEmpty()) {
                act.toast("Nadie conectado ahora. Se entregará solo cuando alguien se conecte (hasta 2 h).")
            }
        }
        root.findViewById<ImageButton>(R.id.btnSendLoc).setOnClickListener { act.sendLocation() }
        peers.setOnClickListener { act.showTab(R.id.nav_nearby) }
        reload()
    }

    fun reload() {
        adapter.setAll(Hub.messages().filter { it.isChat })
        updateEmpty()
        scrollToEnd()
        refreshPeers()
    }

    override fun onMessage(m: Msg) {
        if (!m.isChat) return
        adapter.add(m)
        updateEmpty()
        scrollToEnd()
    }

    override fun onPeersChanged() = refreshPeers()
    override fun onRadar() = refreshPeers()

    fun refreshPeers() {
        val c = Hub.connectedPeers()
        peers.text = if (c.isEmpty()) {
            "🔴 Sin conexión con nadie · toca aquí para buscar a tu familia"
        } else {
            "🟢 " + c.joinToString("   ") { p ->
                val r = p.peerId?.let { Radar.entryFor(it) }
                p.label + (if (r != null) " ${Range.distanceText(r.rssi)}" else "")
            }
        }
    }

    private fun updateEmpty() {
        empty.isVisible = adapter.itemCount == 0
    }

    private fun scrollToEnd() {
        if (adapter.itemCount > 0) list.scrollToPosition(adapter.itemCount - 1)
    }

    private inner class MsgAdapter : RecyclerView.Adapter<MsgAdapter.VH>() {
        private val items = ArrayList<Msg>()

        inner class VH(v: View) : RecyclerView.ViewHolder(v) {
            val row: LinearLayout = v.findViewById(R.id.msgRow)
            val bubble: LinearLayout = v.findViewById(R.id.bubble)
            val from: TextView = v.findViewById(R.id.msgFrom)
            val text: TextView = v.findViewById(R.id.msgText)
            val meta: TextView = v.findViewById(R.id.msgMeta)
        }

        fun setAll(list: List<Msg>) {
            items.clear()
            items.addAll(list.sortedBy { it.ts })
            notifyDataSetChanged()
        }

        /** Inserta en orden de hora (los mensajes sincronizados pueden ser antiguos). */
        fun add(m: Msg) {
            if (items.any { it.id == m.id }) return
            var i = items.size
            while (i > 0 && items[i - 1].ts > m.ts) i--
            items.add(i, m)
            notifyItemInserted(i)
        }

        override fun getItemCount() = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
            VH(LayoutInflater.from(parent.context).inflate(R.layout.item_message, parent, false))

        override fun onBindViewHolder(h: VH, position: Int) {
            val m = items[position]
            val mine = m.fromId == Hub.myId
            h.row.gravity = if (mine) Gravity.END else Gravity.START
            val color = when {
                m.type == MsgType.SOS -> 0xFFC62828.toInt()
                mine -> act.getColor(R.color.mine)
                else -> act.getColor(R.color.surface2)
            }
            ViewCompat.setBackgroundTintList(h.bubble, ColorStateList.valueOf(color))
            h.from.isVisible = !mine
            h.from.text = m.fromName
            h.text.text = Fmt.body(m)
            h.meta.text = Fmt.meta(m)
            h.bubble.setOnClickListener(if (m.hasLocation) View.OnClickListener { act.openMap(m) } else null)
            h.bubble.isClickable = m.hasLocation
        }
    }
}
