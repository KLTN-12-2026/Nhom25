import { LobbyMedia } from './lobby-media';

describe('LobbyMedia local capture lifecycle', () => {
  let media: LobbyMedia;
  let capture: jasmine.Spy;
  function video(): MediaStream {
    const canvas = document.createElement('canvas');
    canvas.width = canvas.height = 8;
    return (canvas as any).captureStream();
  }
  beforeEach(() => {
    media = new LobbyMedia(() => {});
    capture = spyOn(navigator.mediaDevices, 'getUserMedia');
    spyOn(navigator.mediaDevices, 'enumerateDevices').and.returnValue(Promise.resolve([]));
  });
  afterEach(() => media.destroy());

  it('enters with both devices off without prompting for permission', async () => {
    expect((await media.enterRoom()).getTracks().length).toBe(0);
    expect(capture).not.toHaveBeenCalled();
  });

  it('reuses preview tracks on entry and stops them on exit', async () => {
    const stream = video();
    const track = stream.getVideoTracks()[0];
    capture.and.returnValue(Promise.resolve(stream));
    await media.setEnabled('video', true);
    expect((await media.enterRoom()).getVideoTracks()[0]).toBe(track);
    expect(capture.calls.count()).toBe(1);
    media.stop();
    expect(track.readyState).toBe('ended');
  });

  it('stops late permission results after cancellation', async () => {
    let resolve: (stream: MediaStream) => void;
    capture.and.returnValue(new Promise<MediaStream>(done => resolve = done));
    const pending = media.setEnabled('video', true);
    await Promise.resolve();
    media.stop();
    const stream = video();
    resolve(stream);
    await pending;
    expect(stream.getVideoTracks()[0].readyState).toBe('ended');
    expect(media.videoOn).toBe(false);
  });

  it('selects a device without enabling it and uses its exact id when enabled', async () => {
    await media.selectDevice('video', 'chosen-camera');
    expect(capture).not.toHaveBeenCalled();
    capture.and.returnValue(Promise.resolve(video()));
    await media.setEnabled('video', true);
    expect(capture).toHaveBeenCalledWith({ video: {
      deviceId: { exact: 'chosen-camera' },
      width: { ideal: 1280, max: 1280 }, height: { ideal: 720, max: 720 }
    }, audio: false });
  });
});
