import { FormEvent, useCallback, useEffect, useState } from 'react';
import { Account, AnalyticsDailyRow, AnalyticsSummary, api } from '../api';

export default function DashboardPage() {
  const [accounts, setAccounts] = useState<Account[]>([]);
  const [summary, setSummary] = useState<AnalyticsSummary | null>(null);
  const [daily, setDaily] = useState<AnalyticsDailyRow[]>([]);
  const [error, setError] = useState<string | null>(null);
  const [notice, setNotice] = useState<string | null>(null);

  const [newCurrency, setNewCurrency] = useState('RUB');
  const [depositAmount, setDepositAmount] = useState<Record<string, string>>({});
  const [transferFrom, setTransferFrom] = useState('');
  const [transferTo, setTransferTo] = useState('');
  const [transferAmount, setTransferAmount] = useState('');

  const reload = useCallback(async () => {
    try {
      setError(null);
      const [accs, sum, rows] = await Promise.all([
        api.myAccounts(),
        api.analyticsSummary().catch(() => null),
        api.analyticsDaily(7).catch(() => []),
      ]);
      setAccounts(accs);
      setSummary(sum);
      setDaily(rows);
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка загрузки');
    }
  }, []);

  useEffect(() => {
    reload();
  }, [reload]);

  const flash = (msg: string) => {
    setNotice(msg);
    setTimeout(() => setNotice(null), 5000);
  };

  const createAccount = async (e: FormEvent) => {
    e.preventDefault();
    try {
      await api.createAccount(newCurrency.toUpperCase());
      flash(`Счёт в ${newCurrency.toUpperCase()} создан`);
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка создания счёта');
    }
  };

  const deposit = async (accountId: string) => {
    const amount = Number(depositAmount[accountId]);
    if (!amount || amount <= 0) {
      setError('Введите сумму больше нуля');
      return;
    }
    try {
      await api.deposit(accountId, amount);
      flash(`Пополнение на ${amount} выполнено`);
      setDepositAmount({ ...depositAmount, [accountId]: '' });
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка пополнения');
    }
  };

  const transfer = async (e: FormEvent) => {
    e.preventDefault();
    try {
      const res = await api.transfer(transferFrom, transferTo, Number(transferAmount));
      flash(`Перевод ${res.amount} ${res.currency} выполнен, статус: ${res.status}`);
      setTransferAmount('');
      await reload();
    } catch (err) {
      setError(err instanceof Error ? err.message : 'Ошибка перевода');
    }
  };

  return (
    <div data-testid="dashboard">
      {error && (
        <div className="alert alert-danger" data-testid="dashboard-error">
          {error}
        </div>
      )}
      {notice && (
        <div className="alert alert-success" data-testid="dashboard-notice">
          {notice}
        </div>
      )}

      <div className="row g-4">
        <div className="col-lg-7">
          <div className="card shadow-sm">
            <div className="card-header d-flex justify-content-between align-items-center">
              <strong>Мои счета</strong>
              <form className="d-flex gap-2" onSubmit={createAccount}>
                <input
                  className="form-control form-control-sm"
                  style={{ width: '5.5rem' }}
                  data-testid="new-currency-input"
                  value={newCurrency}
                  onChange={(e) => setNewCurrency(e.target.value.toUpperCase())}
                  maxLength={3}
                  pattern="[A-Za-z]{3}"
                  title="Трёхбуквенный код валюты"
                />
                <button className="btn btn-sm btn-outline-primary" data-testid="create-account-button">
                  + Счёт
                </button>
              </form>
            </div>
            <ul className="list-group list-group-flush" data-testid="accounts-list">
              {accounts.length === 0 && (
                <li className="list-group-item text-muted">Счетов пока нет — создайте первый</li>
              )}
              {accounts.map((acc) => (
                <li
                  key={acc.id}
                  className="list-group-item d-flex justify-content-between align-items-center"
                  data-testid={`account-${acc.id}`}
                >
                  <div>
                    <div className="fw-bold" data-testid="account-balance">
                      {acc.balance.toLocaleString('ru-RU')} {acc.currency}
                    </div>
                    <small className="text-muted font-monospace">{acc.id}</small>
                  </div>
                  <div className="d-flex gap-2">
                    <input
                      className="form-control form-control-sm"
                      style={{ width: '7rem' }}
                      placeholder="Сумма"
                      inputMode="decimal"
                      data-testid={`deposit-amount-${acc.id}`}
                      value={depositAmount[acc.id] ?? ''}
                      onChange={(e) =>
                        setDepositAmount({ ...depositAmount, [acc.id]: e.target.value })
                      }
                    />
                    <button
                      className="btn btn-sm btn-success"
                      data-testid={`deposit-button-${acc.id}`}
                      onClick={() => deposit(acc.id)}
                    >
                      Пополнить
                    </button>
                  </div>
                </li>
              ))}
            </ul>
          </div>
        </div>

        <div className="col-lg-5">
          <div className="card shadow-sm mb-4">
            <div className="card-header">
              <strong>Перевод между счетами</strong>
            </div>
            <div className="card-body">
              <form onSubmit={transfer}>
                <div className="mb-2">
                  <label className="form-label">Со счёта</label>
                  <select
                    className="form-select"
                    data-testid="transfer-from"
                    value={transferFrom}
                    onChange={(e) => setTransferFrom(e.target.value)}
                    required
                  >
                    <option value="">— выберите —</option>
                    {accounts.map((a) => (
                      <option key={a.id} value={a.id}>
                        {a.currency} · {a.balance.toLocaleString('ru-RU')} · {a.id.slice(0, 8)}…
                      </option>
                    ))}
                  </select>
                </div>
                <div className="mb-2">
                  <label className="form-label">На счёт (ID)</label>
                  <input
                    className="form-control font-monospace"
                    data-testid="transfer-to"
                    value={transferTo}
                    onChange={(e) => setTransferTo(e.target.value)}
                    placeholder="UUID счёта получателя"
                    required
                  />
                </div>
                <div className="mb-3">
                  <label className="form-label">Сумма</label>
                  <input
                    className="form-control"
                    data-testid="transfer-amount"
                    inputMode="decimal"
                    value={transferAmount}
                    onChange={(e) => setTransferAmount(e.target.value)}
                    required
                  />
                </div>
                <button className="btn btn-primary w-100" data-testid="transfer-submit">
                  Перевести
                </button>
              </form>
            </div>
          </div>

          <div className="card shadow-sm">
            <div className="card-header">
              <strong>Аналитика (ClickHouse)</strong>
            </div>
            <div className="card-body" data-testid="analytics-summary">
              {summary ? (
                <div className="row text-center">
                  <div className="col-6 mb-3">
                    <div className="fs-4 fw-bold">{summary.total_tx}</div>
                    <small className="text-muted">транзакций</small>
                  </div>
                  <div className="col-6 mb-3">
                    <div className="fs-4 fw-bold">
                      {Number(summary.total_turnover ?? 0).toLocaleString('ru-RU')}
                    </div>
                    <small className="text-muted">оборот</small>
                  </div>
                </div>
              ) : (
                <p className="text-muted mb-2">Данных пока нет</p>
              )}
              {daily.length > 0 && (
                <table className="table table-sm mb-0" data-testid="analytics-daily">
                  <thead>
                    <tr>
                      <th>День</th>
                      <th className="text-end">Транзакций</th>
                      <th className="text-end">Оборот</th>
                    </tr>
                  </thead>
                  <tbody>
                    {daily.map((row) => (
                      <tr key={row.day}>
                        <td>{row.day}</td>
                        <td className="text-end">{row.tx_count}</td>
                        <td className="text-end">{Number(row.turnover).toLocaleString('ru-RU')}</td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              )}
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
