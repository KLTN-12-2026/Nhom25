/** Keep streamless transceiver tracks playable when a sender enables devices later. */
export class RemoteMedia {
  readonly stream = new MediaStream();

  receive(event: RTCTrackEvent): void {
    const tracks = event.track ? [event.track] : (event.streams || []).reduce(
      (all, stream) => all.concat(stream.getTracks()), [] as MediaStreamTrack[]);
    for (const track of tracks) {
      if (this.stream.getTracks().includes(track)) continue;
      // A replaced remote track must not leave two competing tracks of one kind.
      this.stream.getTracks().filter(old => old.kind === track.kind)
        .forEach(old => this.stream.removeTrack(old));
      this.stream.addTrack(track);
    }
  }
}
