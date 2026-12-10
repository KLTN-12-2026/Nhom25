import { MediaProgress } from './media-progress';

describe('MediaProgress', () => {
  const stats = (frames: number, audioBytes = 0) => new Map<string, any>([
    ['v', { type: 'inbound-rtp', kind: 'video', framesDecoded: frames }],
    ['a', { type: 'inbound-rtp', kind: 'audio', bytesReceived: audioBytes }]
  ]) as any;
  it('detects frozen frames on an otherwise connected peer and recovers on new frames', () => {
    const monitor = new MediaProgress();
    expect(monitor.observe(stats(10), true, 0)).toBe(false);
    expect(monitor.observe(stats(10), true, 19000)).toBe(false);
    expect(monitor.observe(stats(10), true, 21000)).toBe(true);
    expect(monitor.observe(stats(11), true, 22000)).toBe(false);
  });
  it('does not restart cameras intentionally switched off', () => {
    const monitor = new MediaProgress();
    monitor.observe(stats(0), false, 0);
    expect(monitor.observe(stats(0), false, 60000)).toBe(false);
    expect(monitor.observe(stats(0), true, 61000)).toBe(false);
  });
  it('detects missing initial audio but allows silence after audio has arrived', () => {
    const monitor = new MediaProgress();
    monitor.observe(stats(0), false, 0, true);
    expect(monitor.observe(stats(0), false, 31000, true)).toBe(true);
    expect(monitor.observe(stats(0, 100), false, 32000, true)).toBe(false);
    expect(monitor.observe(stats(0, 100), false, 90000, true)).toBe(false);
  });
  it('gives tracks with no inbound report a grace period', () => {
    const monitor = new MediaProgress();
    monitor.observe(new Map() as any, true, 0);
    expect(monitor.observe(new Map() as any, true, 31000)).toBe(true);
  });
});
