package com.asuna.chat

import org.webrtc.*
import org.json.JSONObject

/** One peer per remote participant; local tracks are shared by all peers. */
class GrupoRTC(
    private val factory: PeerConnectionFactory,
    private val config: PeerConnection.RTCConfiguration,
    private val audio: AudioTrack,
    private val video: VideoTrack?,
    private val send: (Int, JSONObject) -> Unit,
    private val remoteVideo: (Int, VideoTrack) -> Unit,
    private val dispatch: (() -> Unit) -> Unit
) {
    private class Peer(val pc: PeerConnection) {
        var ready = false
        val pending = mutableListOf<IceCandidate>()
    }
    private val peers = mutableMapOf<Int, Peer>()
    private fun observer(created: (SessionDescription) -> Unit = {}, set: () -> Unit = {}) = object : SdpObserver {
        override fun onCreateSuccess(d: SessionDescription) { dispatch { created(d) } }
        override fun onSetSuccess() { dispatch(set) }
        override fun onCreateFailure(e: String?) {}
        override fun onSetFailure(e: String?) {}
    }
    private fun peer(id: Int): Peer? {
        peers[id]?.let { return it }
        val pc = factory.createPeerConnection(config, object : PeerConnection.Observer {
            override fun onIceCandidate(c: IceCandidate) { dispatch {
                if (peers.containsKey(id)) send(id, JSONObject().put("ice", JSONObject().put("sdpMid", c.sdpMid).put("sdpMLineIndex", c.sdpMLineIndex).put("candidate", c.sdp)))
            } }
            override fun onAddTrack(r: RtpReceiver, s: Array<out MediaStream>) {
                (r.track() as? VideoTrack)?.let { t -> dispatch { if (peers.containsKey(id)) remoteVideo(id,t) } }
            }
            override fun onSignalingChange(s: PeerConnection.SignalingState) {}
            override fun onIceConnectionChange(s: PeerConnection.IceConnectionState) {}
            override fun onIceConnectionReceivingChange(b: Boolean) {}
            override fun onIceGatheringChange(s: PeerConnection.IceGatheringState) {}
            override fun onIceCandidatesRemoved(c: Array<out IceCandidate>) {}
            override fun onAddStream(s: MediaStream) {}
            override fun onRemoveStream(s: MediaStream) {}
            override fun onDataChannel(d: DataChannel) {}
            override fun onRenegotiationNeeded() {}
        }) ?: return null
        val p = Peer(pc)
        peers[id] = p
        pc.addTrack(audio,listOf("grupo"))
        // 📹 Aunque yo no mande video, quiero recibir el de los demás (sin esto, el video no llegaba)
        if (video != null) pc.addTrack(video, listOf("grupo"))
        else pc.addTransceiver(MediaStreamTrack.MediaType.MEDIA_TYPE_VIDEO, RtpTransceiver.RtpTransceiverInit(RtpTransceiver.RtpTransceiverDirection.RECV_ONLY))
        return p
    }
    private fun local(id: Int, p: Peer, d: SessionDescription) {
        p.pc.setLocalDescription(observer(set = {
            if (peers[id] === p) send(id,JSONObject().put("sdp",JSONObject().put("type",if(d.type == SessionDescription.Type.OFFER) "offer" else "answer").put("sdp",d.description)))
        }),d)
    }
    fun sync(self: Int, ids: Set<Int>) {
        peers.keys.filter { it !in ids }.forEach { remove(it) }
        ids.filter { it != self && it !in peers }.forEach { id ->
            if (self < id) peer(id)?.let { p -> p.pc.createOffer(observer(created = { local(id,p,it) }),MediaConstraints()) }
        }
    }
    fun signal(id: Int, data: JSONObject) {
        val p = peer(id) ?: return
        data.optJSONObject("sdp")?.let { s ->
            val type = if(s.optString("type") == "offer") SessionDescription.Type.OFFER else SessionDescription.Type.ANSWER
            p.pc.setRemoteDescription(observer(set = {
                if (peers[id] === p) {
                    p.ready = true
                    p.pending.forEach { p.pc.addIceCandidate(it) }; p.pending.clear()
                    if(type == SessionDescription.Type.OFFER) p.pc.createAnswer(observer(created = { local(id,p,it) }),MediaConstraints())
                }
            }),SessionDescription(type,s.optString("sdp")))
        }
        data.optJSONObject("ice")?.let { i ->
            val c = IceCandidate(i.optString("sdpMid"),i.optInt("sdpMLineIndex"),i.optString("candidate"))
            if(p.ready) p.pc.addIceCandidate(c) else p.pending.add(c)
        }
    }
    fun remove(id: Int) { peers.remove(id)?.pc?.let { it.close(); it.dispose() } }
    fun close() { peers.keys.toList().forEach { remove(it) } }
}
