import { FormEvent, useState } from 'react';
import { api, setToken } from '../api';

interface Props {
  onLogin: () => void;
}

export default function LoginPage({ onLogin }: Props) {
  const [mode, setMode] = useState<'login' | 'register'>('login');
  const [username, setUsername] = useState('');
  const [password, setPassword] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);
  const [loading, setLoading] = useState(false);

  const submit = async (e: FormEvent) => {
    e.preventDefault();
    setError(null);
    setInfo(null);
    setLoading(true);
    try {
      if (mode === 'register') {
        await api.register(username, password);
        setInfo('Регистрация успешна — теперь войдите');
        setMode('login');
      } else {
        const token = await api.login(username, password);
        setToken(token.accessToken);
        onLogin();
      }
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка запроса');
    } finally {
      setLoading(false);
    }
  };

  return (
    <div className="row justify-content-center">
      <div className="col-md-5 col-lg-4">
        <div className="card shadow-sm" data-testid="login-card">
          <div className="card-body">
            <h5 className="card-title mb-3">
              {mode === 'login' ? 'Вход в SimplePay' : 'Регистрация'}
            </h5>
            {error && (
              <div className="alert alert-danger py-2" data-testid="login-error">
                {error}
              </div>
            )}
            {info && (
              <div className="alert alert-success py-2" data-testid="login-info">
                {info}
              </div>
            )}
            <form onSubmit={submit}>
              <div className="mb-3">
                <label htmlFor="username" className="form-label">
                  Имя пользователя
                </label>
                <input
                  id="username"
                  data-testid="username-input"
                  className="form-control"
                  value={username}
                  onChange={(e) => setUsername(e.target.value)}
                  autoComplete="username"
                  required
                />
              </div>
              <div className="mb-3">
                <label htmlFor="password" className="form-label">
                  Пароль
                </label>
                <input
                  id="password"
                  data-testid="password-input"
                  type="password"
                  className="form-control"
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  autoComplete={mode === 'login' ? 'current-password' : 'new-password'}
                  required
                  minLength={mode === 'register' ? 6 : undefined}
                />
              </div>
              <button
                type="submit"
                className="btn btn-primary w-100"
                data-testid="login-submit"
                disabled={loading}
              >
                {loading ? 'Подождите…' : mode === 'login' ? 'Войти' : 'Зарегистрироваться'}
              </button>
            </form>
            <div className="text-center mt-3">
              <button
                className="btn btn-link btn-sm"
                data-testid="toggle-mode"
                onClick={() => {
                  setMode(mode === 'login' ? 'register' : 'login');
                  setError(null);
                  setInfo(null);
                }}
              >
                {mode === 'login' ? 'Нет аккаунта? Регистрация' : 'Уже есть аккаунт? Войти'}
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
