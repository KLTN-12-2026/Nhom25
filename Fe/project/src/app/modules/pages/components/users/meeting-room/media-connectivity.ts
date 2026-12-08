export type MediaRoute = 'relay' | 'direct' | 'unknown';

export function hasTurnServer(config: RTCConfiguration): boolean {
  return (config.iceServers || []).some(server => {
    const urls = typeof server.urls === 'string' ? [server.urls] : server.urls || [];
    return urls.some(url => /^turns?:/i.test(url)) && !!server.username && !!server.credential;
  });
}

/** Report only the selected route, never addresses, SDP or credentials. */
export function selectedMediaRoute(stats: RTCStatsReport): MediaRoute {
  const reports = new Map<string, any>();
  stats.forEach((report, id) => reports.set(id, report));
  let pair: any;
  stats.forEach(report => {
    if (report.type === 'transport' && report.selectedCandidatePairId)
      pair = reports.get(report.selectedCandidatePairId);
  });
  if (!pair) stats.forEach(report => {
    if (report.type === 'candidate-pair' && report.state === 'succeeded' && report.nominated) pair = report;
  });
  if (!pair) return 'unknown';
  const local = reports.get(pair.localCandidateId), remote = reports.get(pair.remoteCandidateId);
  if (!local || !remote) return 'unknown';
  return local.candidateType === 'relay' || remote.candidateType === 'relay' ? 'relay' : 'direct';
}

/** A relay candidate proves allocation, not that another participant receives video. */
export async function probeTurnAllocation(config: RTCConfiguration, signal: AbortSignal, timeoutMs = 12000): Promise<boolean> {
  if (!hasTurnServer(config) || signal.aborted) return false;
  const pc = new RTCPeerConnection({ iceServers: config.iceServers, iceTransportPolicy: 'relay' });
  try {
    return await new Promise<boolean>((resolve, reject) => {
      let finished = false;
      const finish = (success: boolean, error?: any) => {
        if (finished) return;
        finished = true; clearTimeout(timer); signal.removeEventListener('abort', abort);
        pc.onicecandidate = null;
        if (error) reject(error); else resolve(success);
      };
      const abort = () => finish(false);
      const timer = setTimeout(() => finish(false), timeoutMs);
      signal.addEventListener('abort', abort);
      pc.onicecandidate = event => {
        if (event.candidate?.type === 'relay' || /\btyp relay\b/.test(event.candidate?.candidate || '')) finish(true);
        else if (!event.candidate) finish(false);
      };
      pc.createDataChannel('turn-allocation-check');
      pc.createOffer().then(offer => { if (!finished) return pc.setLocalDescription(offer); })
        .catch(error => finish(false, error));
    });
  } finally { pc.close(); }
}
