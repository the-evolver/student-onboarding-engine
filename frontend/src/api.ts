// Thin fetch wrapper. Admin calls ride the session cookie and echo the XSRF-TOKEN cookie as a header.
// Student-app calls use a bearer token instead (see studentApi).

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public details?: unknown) {
    super(message);
  }
}

function xsrf(): string | undefined {
  return document.cookie.split('; ').find((c) => c.startsWith('XSRF-TOKEN='))?.split('=')[1];
}

async function request<T>(method: string, path: string, body?: unknown, headers: Record<string, string> = {}): Promise<T> {
  const h: Record<string, string> = { Accept: 'application/json', ...headers };
  if (body !== undefined) h['Content-Type'] = 'application/json';
  if (method !== 'GET') {
    const t = xsrf();
    if (t) h['X-XSRF-TOKEN'] = decodeURIComponent(t);
  }
  const res = await fetch(path, { method, headers: h, credentials: 'same-origin', body: body === undefined ? undefined : JSON.stringify(body) });
  const text = await res.text();
  const data = text ? JSON.parse(text) : {};
  if (!res.ok) throw new ApiError(res.status, data.error ?? 'ERROR', data.message ?? res.statusText, data.details);
  return data as T;
}

export const api = {
  get: <T = any>(p: string) => request<T>('GET', p),
  post: <T = any>(p: string, b?: unknown, h?: Record<string, string>) => request<T>('POST', p, b ?? {}, h),
  put: <T = any>(p: string, b: unknown) => request<T>('PUT', p, b),
  del: <T = any>(p: string) => request<T>('DELETE', p),
};

const STUDENT_KEY = 'demo-student-token';
export const studentApi = {
  token: () => sessionStorage.getItem(STUDENT_KEY),
  setToken: (t: string | null) => (t ? sessionStorage.setItem(STUDENT_KEY, t) : sessionStorage.removeItem(STUDENT_KEY)),
  get: <T = any>(p: string) => request<T>('GET', p, undefined, { Authorization: `Bearer ${studentApi.token()}` }),
  post: <T = any>(p: string, b?: unknown) => request<T>('POST', p, b ?? {}, { Authorization: `Bearer ${studentApi.token()}` }),
};

/** Pages listen for this to reload after the clock moves or an action runs. */
export const DATA_CHANGED = 'data-changed';
export const notifyChanged = () => window.dispatchEvent(new Event(DATA_CHANGED));

export const errorText = (e: unknown) =>
  e instanceof ApiError ? `${e.message}${Array.isArray(e.details) ? ': ' + (e.details as string[]).join('; ') : ''}` : String(e);
