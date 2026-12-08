import { hasTurnServer, probeTurnAllocation, selectedMediaRoute } from './media-connectivity';

describe('Media connectivity diagnostics', () => {
  const config = { iceServers: [{ urls: 'turn:relay.example:3478', username: 'test', credential: 'synthetic' }] };
  it('distinguishes authenticated TURN from STUN-only or incomplete configuration', () => {
    expect(hasTurnServer(config)).toBe(true);
    expect(hasTurnServer({ iceServers: [{ urls: 'stun:stun.example' }] })).toBe(false);
    expect(hasTurnServer({ iceServers: [{ urls: 'turn:relay.example' }] })).toBe(false);
  });
  it('reports only the selected candidate pair and checks both sides for relay', () => {
    const stats = new Map<string, any>([
      ['transport', { type: 'transport', selectedCandidatePairId: 'selected' }],
      ['selected', { type: 'candidate-pair', localCandidateId: 'local', remoteCandidateId: 'remote' }],
      ['local', { candidateType: 'host' }], ['remote', { candidateType: 'relay' }],
      ['other', { type: 'candidate-pair', state: 'succeeded', nominated: true }]
    ]);
    expect(selectedMediaRoute(stats as any)).toBe('relay');
    stats.set('remote', { candidateType: 'srflx' });
    expect(selectedMediaRoute(stats as any)).toBe('direct');
    expect(selectedMediaRoute(new Map() as any)).toBe('unknown');
  });
  it('uses nominated succeeded pair when transport stats are unavailable', () => {
    expect(selectedMediaRoute(new Map<string, any>([
      ['pair', { type: 'candidate-pair', state: 'succeeded', nominated: true, localCandidateId: 'a', remoteCandidateId: 'b' }],
      ['a', { candidateType: 'relay' }], ['b', { candidateType: 'srflx' }]
    ]) as any)).toBe('relay');
  });
  function mockPeer(): any {
    const pc = { createDataChannel: jasmine.createSpy('dataChannel'), close: jasmine.createSpy('close'), onicecandidate: null,
      createOffer: jasmine.createSpy('offer').and.returnValue(Promise.resolve({ type: 'offer', sdp: 'v=test' })),
      setLocalDescription: jasmine.createSpy('description').and.returnValue(Promise.resolve()) };
    spyOn(window, 'RTCPeerConnection').and.returnValue(pc as any);
    return pc;
  }
  it('probes with relay-only without opening camera and closes on allocation', async () => {
    const pc = mockPeer();
    const result = probeTurnAllocation(config, new AbortController().signal);
    pc.onicecandidate({ candidate: { type: 'relay' } });
    expect(await result).toBe(true);
    expect(window.RTCPeerConnection).toHaveBeenCalledWith({ iceServers: config.iceServers, iceTransportPolicy: 'relay' });
    expect(pc.close).toHaveBeenCalledTimes(1);
  });
  it('does not misreport an exhausted gathering as successful TURN', async () => {
    const pc = mockPeer();
    const result = probeTurnAllocation(config, new AbortController().signal);
    pc.onicecandidate({ candidate: null });
    expect(await result).toBe(false); expect(pc.close).toHaveBeenCalledTimes(1);
  });
  it('closes the diagnostic connection when the user leaves', async () => {
    const pc = mockPeer(); const abort = new AbortController();
    const result = probeTurnAllocation(config, abort.signal); abort.abort();
    expect(await result).toBe(false); expect(pc.close).toHaveBeenCalledTimes(1);
  });
  it('bounds a stalled relay allocation attempt', async () => {
    const pc = mockPeer();
    expect(await probeTurnAllocation(config, new AbortController().signal, 10)).toBe(false);
    expect(pc.close).toHaveBeenCalledTimes(1);
  });
});
