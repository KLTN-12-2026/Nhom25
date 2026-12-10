/** Detect stalled video without treating an intentionally muted microphone as a failure. */
export class MediaProgress {
  private previous = -1;
  private since = 0;
  private audioSince: number | null = null;
  private audioReceived = false;
  get hasReceivedAudio(): boolean { return this.audioReceived; }
  videoAdvanced = false;
  observe(stats: RTCStatsReport, videoExpected: boolean, now: number, audioExpected = false): boolean {
    let progress = 0;
    let supported = false;
    stats.forEach(report => {
      if (report.type === 'inbound-rtp' && (report.kind || report.mediaType) === 'video'
          && (typeof report.framesDecoded === 'number' || typeof report.bytesReceived === 'number')) {
        progress += typeof report.framesDecoded === 'number' ? report.framesDecoded : report.bytesReceived;
        supported = true;
      }
      if (report.type === 'inbound-rtp' && (report.kind || report.mediaType) === 'audio'
          && report.bytesReceived > 0) this.audioReceived = true;
    });
    this.videoAdvanced = progress > 0 && progress > this.previous;
    if (!audioExpected) this.audioSince = null;
    else if (this.audioSince === null) this.audioSince = now;
    const missingAudio = !this.audioReceived && this.audioSince !== null && now - this.audioSince >= 30000;
    if (!videoExpected || progress !== this.previous) {
      this.previous = progress; this.since = now; return missingAudio;
    }
    return missingAudio || now - this.since >= (supported ? 20000 : 30000);
  }
}
