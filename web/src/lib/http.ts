export class ApiError extends Error {
  constructor(
    message: string,
    readonly code: 'not-found' | 'rate-limited' | 'no-data' | 'network' | 'auth' | 'server',
    readonly retryInSeconds?: number,
  ) {
    super(message);
    this.name = 'ApiError';
  }
}

export type FetchLike = (input: string, init?: RequestInit) => Promise<Response>;

const sleep = (ms: number) => new Promise((resolve) => setTimeout(resolve, ms));

/**
 * GET JSON with one automatic retry after a short rate-limit wait.
 * Returns null for "204 No Content" (ListenBrainz uses it when statistics are not computed yet).
 */
export async function getJson<T>(fetcher: FetchLike, url: string, init: RequestInit = {}): Promise<T | null> {
  for (let attempt = 0; attempt < 2; attempt++) {
    let response: Response;
    try {
      response = await fetcher(url, { ...init, headers: { Accept: 'application/json', ...(init.headers ?? {}) } });
    } catch {
      throw new ApiError('network', 'network');
    }
    if (response.status === 429) {
      const wait = Number(response.headers.get('X-RateLimit-Reset-In') ?? '');
      if (attempt === 0 && Number.isFinite(wait) && wait > 0 && wait <= 5) {
        await sleep(wait * 1000);
        continue;
      }
      throw new ApiError('rate-limited', 'rate-limited', Number.isFinite(wait) && wait > 0 ? wait : undefined);
    }
    if (response.status === 204) return null;
    if (response.status === 404) throw new ApiError('not-found', 'not-found');
    if (response.status === 401 || response.status === 403) throw new ApiError('auth', 'auth');
    if (!response.ok) throw new ApiError(`HTTP ${response.status}`, 'server');
    return (await response.json()) as T;
  }
  throw new ApiError('rate-limited', 'rate-limited');
}
