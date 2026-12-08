/** Device capture only. This class has no signaling, upload or peer connection. */
export class LobbyMedia {
  stream: MediaStream | null = null;
  devices: MediaDeviceInfo[] = [];
  cameraId = '';
  microphoneId = '';
  error = '';
  level = 0;
  private versions = { audio: 0, video: 0 };
  private wanted = { audio: false, video: false };
  private jobs: { audio: Promise<void> | null; video: Promise<void> | null } = { audio: null, video: null };
  private closed = false;
  private previewMode = true;
  private meter: AudioContext | null = null;
  private meterSource: MediaStreamAudioSourceNode | null = null;
  private meterTimer: any;

  constructor(private changed: () => void, private measured: () => void = () => {}) {}
  get busy(): boolean { return !!this.jobs.audio || !!this.jobs.video; }
  get videoOn(): boolean { return !!this.stream?.getVideoTracks().some(t => t.readyState === 'live' && t.enabled); }
  get audioOn(): boolean { return !!this.stream?.getAudioTracks().some(t => t.readyState === 'live' && t.enabled); }
  get cameras(): MediaDeviceInfo[] { return this.devices.filter(d => d.kind === 'videoinput'); }
  get microphones(): MediaDeviceInfo[] { return this.devices.filter(d => d.kind === 'audioinput'); }
  get meterAvailable(): boolean { return this.meter?.state === 'running'; }
  ensureStream(): MediaStream { return this.stream || (this.stream = new MediaStream()); }

  async refreshDevices(): Promise<void> {
    try {
      const devices = await navigator.mediaDevices.enumerateDevices();
      if (!this.closed) { this.devices = devices; this.changed(); }
    } catch (_) { /* Capture still works using the default device. */ }
  }

  setEnabled(kind: 'audio' | 'video', enabled: boolean): Promise<void> {
    if (this.closed) return Promise.resolve();
    const version = ++this.versions[kind];
    this.wanted[kind] = enabled;
    this.error = '';
    this.removeTracks(kind);
    if (!enabled) { this.changed(); return Promise.resolve(); }
    const id = kind === 'video' ? this.cameraId : this.microphoneId;
    const device = id ? { deviceId: { exact: id } } : {};
    // Reused for preview, room entry, camera toggles and device switching.
    const constraint = kind === 'video' ? {
      ...device,
      width: { ideal: 1280, max: 1280 },
      height: { ideal: 720, max: 720 }
    } : id ? device : true;
    const capture = async () => {
      try {
        if (!navigator.mediaDevices?.getUserMedia) throw new Error('MediaNotSupported');
        const stream = await navigator.mediaDevices.getUserMedia({
          video: kind === 'video' ? constraint : false, audio: kind === 'audio' ? constraint : false
        });
        if (this.closed || version !== this.versions[kind] || !this.wanted[kind]) {
          stream.getTracks().forEach(t => t.stop()); return;
        }
        const tracks = stream.getTracks().filter(t => t.kind === kind && t.readyState === 'live');
        if (!tracks.length) { stream.getTracks().forEach(t => t.stop()); throw new Error('NotFoundError'); }
        for (const track of stream.getTracks()) {
          if (!tracks.includes(track)) { track.stop(); continue; }
          this.ensureStream().addTrack(track);
          track.onended = () => {
            if (version !== this.versions[kind] || this.closed) return;
            this.removeTracks(kind); this.wanted[kind] = false;
            this.changed();
          };
        }
        if (kind === 'audio' && this.previewMode) this.startMeter();
        await this.refreshDevices();
      } catch (err) {
        if (version !== this.versions[kind] || this.closed) return;
        this.wanted[kind] = false;
        const device = kind === 'video' ? 'camera' : 'micro';
        this.error = err.name === 'NotAllowedError'
          ? `Chưa được cấp quyền ${device}. Hãy cho phép thiết bị trong cài đặt trình duyệt.`
          : err.name === 'NotReadableError' ? `${device} đang bị ứng dụng khác sử dụng.`
          : `Không mở được ${device}. Hãy kiểm tra thiết bị hoặc chọn lại thiết bị khác.`;
      } finally {
        if (this.jobs[kind] === job) this.jobs[kind] = null;
        if (!this.closed) this.changed();
      }
    };
    // Defer to ensure the job is registered even if getUserMedia throws synchronously.
    const job = Promise.resolve().then(capture);
    this.jobs[kind] = job;
    this.changed();
    return job;
  }

  async selectDevice(kind: 'audio' | 'video', id: string): Promise<void> {
    const wasOn = kind === 'video' ? this.videoOn : this.audioOn;
    if (kind === 'video') this.cameraId = id; else this.microphoneId = id;
    if (wasOn) await this.setEnabled(kind, true);
  }

  async enterRoom(): Promise<MediaStream> {
    await Promise.all((['audio', 'video'] as const).map(kind => this.wanted[kind] ? this.jobs[kind] : null));
    this.previewMode = false;
    this.stopMeter();
    return this.ensureStream();
  }

  stop(): void {
    for (const kind of ['audio', 'video'] as const) {
      ++this.versions[kind]; this.wanted[kind] = false; this.removeTracks(kind);
    }
    this.changed();
  }
  destroy(): void { this.closed = true; this.stop(); }

  private removeTracks(kind: 'audio' | 'video'): void {
    this.stream?.getTracks().filter(t => t.kind === kind).forEach(track => {
      track.onended = null; this.stream.removeTrack(track); track.stop();
    });
    if (kind === 'audio') this.stopMeter();
  }
  private startMeter(): void {
    this.stopMeter();
    try {
      const Context = window.AudioContext || (window as any).webkitAudioContext;
      const context: AudioContext = new Context(); this.meter = context;
      const analyser = context.createAnalyser(); analyser.fftSize = 256;
      this.meterSource = context.createMediaStreamSource(new MediaStream(this.stream.getAudioTracks()));
      this.meterSource.connect(analyser); // Never connect the microphone to the speakers.
      context.resume().then(() => this.measured()).catch(() => {});
      const data = new Uint8Array(analyser.fftSize);
      this.meterTimer = setInterval(() => {
        analyser.getByteTimeDomainData(data);
        const rms = Math.sqrt(data.reduce((sum, value) => sum + Math.pow((value - 128) / 128, 2), 0) / data.length);
        const next = Math.min(100, Math.round(rms * 300));
        if (Math.abs(next - this.level) >= 2) { this.level = next; this.measured(); }
      }, 100);
    } catch (_) { this.stopMeter(); }
  }
  private stopMeter(): void {
    clearInterval(this.meterTimer); this.meterTimer = null;
    this.meterSource?.disconnect(); this.meterSource = null;
    if (this.meter) this.meter.close().catch(() => {});
    this.meter = null; this.level = 0;
  }
}
