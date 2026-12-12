import { useState } from 'react';
import { getToken, setToken } from './api';
import LoginPage from './pages/LoginPage';
import DashboardPage from './pages/DashboardPage';

export default function App() {
  const [authenticated, setAuthenticated] = useState<boolean>(!!getToken());

  const handleLogout = () => {
    setToken(null);
    setAuthenticated(false);
  };

  return (
    <div className="min-vh-100 bg-light">
      <nav className="navbar navbar-dark bg-primary">
        <div className="container">
          <span className="navbar-brand mb-0 h1" data-testid="app-title">
            SimplePay Ledger
          </span>
          {authenticated && (
            <button
              className="btn btn-outline-light btn-sm"
              data-testid="logout-button"
              onClick={handleLogout}
            >
              Выйти
            </button>
          )}
        </div>
      </nav>
      <main className="container py-4">
        {authenticated ? (
          <DashboardPage />
        ) : (
          <LoginPage onLogin={() => setAuthenticated(true)} />
        )}
      </main>
    </div>
  );
}
