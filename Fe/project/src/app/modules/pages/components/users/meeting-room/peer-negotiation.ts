/** One serialized signaling pipeline per remote participant. */
export class PeerNegotiation {
  private tail: Promise<void> = Promise.resolve();
  private candidates: RTCIceCandidateInit[] = [];
  private ignoreOffer = false;
  private stopped = false;
  private lastOfferAt = -Infinity;

  constructor(private pc: RTCPeerConnection, private polite: boolean,
              private send: (description: RTCSessionDescriptionInit) => void) {}

  stop(): void { this.stopped = true; this.candidates = []; }

  private run(action: () => Promise<void>): Promise<void> {
    const task = this.tail.then(async () => { if (!this.stopped) await action(); });
    // A rejected operation must not poison later signals.
    this.tail = task.catch(() => {});
    return task;
  }

  offer(restart = false): Promise<void> {
    return this.run(async () => {
      if (restart && this.pc.signalingState === 'have-local-offer' && Date.now() - this.lastOfferAt < 8000) return;
      if (restart && this.pc.signalingState === 'have-local-offer')
        await this.pc.setLocalDescription({ type: 'rollback' });
      if (this.pc.signalingState !== 'stable') return;
      const offer = await this.pc.createOffer(restart ? { iceRestart: true } : undefined);
      if (this.stopped) return;
      await this.pc.setLocalDescription(offer);
      this.lastOfferAt = Date.now();
      if (!this.stopped) this.send(this.pc.localDescription);
    });
  }

  receive(signal: { type: string; sdp?: RTCSessionDescriptionInit; candidate?: RTCIceCandidateInit }): Promise<void> {
    return this.run(async () => {
      if (signal.type === 'ice-candidate') {
        if (!signal.candidate || !signal.candidate.candidate) return;
        // ICE for an answer may arrive while the colliding offer is ignored.
        // Keep it until the accepted SDP identifies the actual ICE generation.
        if (this.pc.remoteDescription && !this.ignoreOffer && this.matchesRemoteIce(signal.candidate))
          await this.pc.addIceCandidate(signal.candidate);
        else {
          this.candidates.push(signal.candidate);
          if (this.candidates.length > 256) this.candidates.shift();
        }
        return;
      }
      const description = signal.sdp;
      if (!description || description.type !== signal.type || !description.sdp || !description.sdp.startsWith('v='))
        throw new Error('Invalid remote SDP');
      const collision = description.type === 'offer' && this.pc.signalingState !== 'stable';
      this.ignoreOffer = collision && !this.polite;
      if (this.ignoreOffer) return;
      if (description.type === 'answer' && this.pc.signalingState !== 'have-local-offer') return;
      // setRemoteDescription(offer) atomically performs implicit rollback on
      // the polite side, preserving ICE gathering during glare (modern WebRTC).
      await this.pc.setRemoteDescription(description);
      for (const candidate of this.candidates.splice(0)) {
        if (!this.matchesRemoteIce(candidate)) continue;
        try { await this.pc.addIceCandidate(candidate); }
        catch (err) { console.warn('Discarded stale ICE candidate', (err as Error).name); }
      }
      if (description.type === 'offer') {
        const answer = await this.pc.createAnswer();
        if (this.stopped) return;
        await this.pc.setLocalDescription(answer);
        if (!this.stopped) this.send(this.pc.localDescription);
      }
    });
  }

  private matchesRemoteIce(candidate: RTCIceCandidateInit): boolean {
    const fragment = (candidate as RTCIceCandidateInit & { usernameFragment?: string }).usernameFragment;
    return !fragment || (this.pc.remoteDescription?.sdp || '').split(/\r?\n/)
      .some(line => line === 'a=ice-ufrag:' + fragment);
  }
}
