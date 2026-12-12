// Клиент API SimplePay Ledger. Базовый URL — тот же origin (/api маршрутизирует Traefik).

export interface TokenResponse {
  accessToken: string;
  tokenType: string;
  expiresInSeconds: number;
}

export interface Account {
  id: string;
  currency: string;
  balance: number;
  createdAt: string;
}

export interface TransferResponse {
  transactionId: string;
  status: string;
  idempotencyKey: string;
  amount: number;
  currency: string;
  createdAt: string;
}

export interface AnalyticsSummary {
  total_tx: number;
  total_turnover: number;
  avg_amount: number;
  max_amount: number;
}

export interface AnalyticsDailyRow {
  day: string;
  tx_count: number;
  turnover: number;
}

const TOKEN_KEY = 'simplepay_token';

/**
 * crypto.randomUUID() доступен только в secure context (HTTPS/localhost).
 * Развёрнутый контур отдаётся по HTTP (не localhost при просмотре
 * с другой машины), поэтому нужен фолбэк.
 */
export function uuid(): string {
  if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
    return crypto.randomUUID();
  }
  return 'xxxxxxxx-xxxx-4xxx-yxxx-xxxxxxxxxxxx'.replace(/[xy]/g, (c) => {
    const r = (Math.random() * 16) | 0;
    return (c === 'x' ? r : (r & 0x3) | 0x8).toString(16);
  });
}

export function getToken(): string | null {
  return localStorage.getItem(TOKEN_KEY);
}

export function setToken(token: string | null): void {
  if (token) {
    localStorage.setItem(TOKEN_KEY, token);
  } else {
    localStorage.removeItem(TOKEN_KEY);
  }
}

async function request<T>(path: string, options: RequestInit = {}): Promise<T> {
  const headers: Record<string, string> = {
    'Content-Type': 'application/json',
    ...(options.headers as Record<string, string>),
  };
  const token = getToken();
  if (token) {
    headers['Authorization'] = `Bearer ${token}`;
  }
  const res = await fetch(path, { ...options, headers });
  if (res.status === 401) {
    setToken(null);
    throw new Error('Сессия истекла — войдите снова');
  }
  if (!res.ok) {
    const text = await res.text();
    let message = text;
    try {
      const parsed = JSON.parse(text);
      message = parsed.message || parsed.error || text;
    } catch {
      // оставляем сырой текст
    }
    throw new Error(message || `HTTP ${res.status}`);
  }
  return res.json() as Promise<T>;
}

export const api = {
  login(username: string, password: string): Promise<TokenResponse> {
    return request<TokenResponse>('/api/auth/login', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    });
  },

  register(username: string, password: string): Promise<{ id: string; username: string }> {
    return request('/api/auth/register', {
      method: 'POST',
      body: JSON.stringify({ username, password }),
    });
  },

  myAccounts(): Promise<Account[]> {
    return request<Account[]>('/api/accounts/my');
  },

  createAccount(currency: string): Promise<Account> {
    return request<Account>('/api/accounts', {
      method: 'POST',
      body: JSON.stringify({ currency }),
    });
  },

  deposit(accountId: string, amount: number): Promise<Account> {
    return request<Account>(`/api/accounts/${accountId}/deposit`, {
      method: 'POST',
      body: JSON.stringify({ amount }),
    });
  },

  transfer(fromAccountId: string, toAccountId: string, amount: number): Promise<TransferResponse> {
    return request<TransferResponse>('/api/transfers', {
      method: 'POST',
      headers: { 'Idempotency-Key': uuid() },
      body: JSON.stringify({ fromAccountId, toAccountId, amount }),
    });
  },

  async analyticsSummary(): Promise<AnalyticsSummary | null> {
    const raw = await request<{ data: AnalyticsSummary[] }>('/api/analytics/summary');
    return raw.data?.[0] ?? null;
  },

  async analyticsDaily(days = 7): Promise<AnalyticsDailyRow[]> {
    const raw = await request<{ data: AnalyticsDailyRow[] }>(`/api/analytics/daily?days=${days}`);
    return raw.data ?? [];
  },
};
