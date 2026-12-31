import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router';
import { readSession } from '../../../auth.js';
import { describeError } from '../../groups/errors.js';
import { listModerationReports, reviewModerationReport } from '../api.js';
import { formatMessageTime } from '../chatUtils.js';
import '../chat.css';

const STATUS_FILTERS = ['OPEN', 'UNDER_REVIEW', 'ACTIONED', 'DISMISSED', ''];

export default function ModerationPage() {
  const session = readSession();
  const isAdmin = String(session?.role || '').toUpperCase() === 'ADMIN';
  const [statusFilter, setStatusFilter] = useState('OPEN');
  const [reports, setReports] = useState([]);
  const [loading, setLoading] = useState(true);
  const [error, setError] = useState('');
  const [notes, setNotes] = useState({});
  const [busyId, setBusyId] = useState(null);

  const load = useCallback(async () => {
    if (!isAdmin) return;
    setLoading(true);
    setError('');
    try {
      const data = await listModerationReports({ status: statusFilter || undefined });
      setReports(Array.isArray(data) ? data : []);
    } catch (err) {
      setError(describeError(err, { 403: 'Moderator access requires an ADMIN account.' }));
    } finally {
      setLoading(false);
    }
  }, [isAdmin, statusFilter]);

  useEffect(() => {
    load();
  }, [load]);

  const act = async (reportId, status, deleteMessage = false) => {
    setBusyId(reportId);
    setError('');
    try {
      await reviewModerationReport(reportId, {
        status,
        resolutionNote: (notes[reportId] || '').trim() || undefined,
        deleteMessage,
      });
      await load();
    } catch (err) {
      setError(describeError(err));
    } finally {
      setBusyId(null);
    }
  };

  if (!isAdmin) {
    return (
      <main className="mod-page">
        <header className="mod-page__header">
          <h1>Moderation queue</h1>
          <Link className="pill-button pill-button--outline" to="/dashboard">Back to CircleUp</Link>
        </header>
        <p className="chat-banner" role="alert">Only platform moderators (ADMIN) can access this page.</p>
      </main>
    );
  }

  return (
    <main className="mod-page">
      <header className="mod-page__header">
        <div>
          <h1>Moderation queue</h1>
          <p className="mod-page__sub">Review reported chat messages across CircleUp.</p>
        </div>
        <Link className="pill-button pill-button--outline" to="/dashboard">Back to CircleUp</Link>
      </header>

      <div className="mod-page__filters" role="tablist" aria-label="Filter reports by status">
        {STATUS_FILTERS.map((s) => (
          <button
            key={s || 'ALL'}
            type="button"
            role="tab"
            aria-selected={statusFilter === s}
            className={`mod-filter${statusFilter === s ? ' is-active' : ''}`}
            onClick={() => setStatusFilter(s)}
          >
            {s || 'ALL'}
          </button>
        ))}
      </div>

      {error && <p className="chat-banner" role="alert">{error}</p>}

      {loading ? (
        <p className="mod-page__empty">Loading reports…</p>
      ) : reports.length === 0 ? (
        <p className="mod-page__empty">No reports in this queue.</p>
      ) : (
        <ul className="mod-list">
          {reports.map((report) => {
            const terminal = report.status === 'ACTIONED' || report.status === 'DISMISSED';
            const busy = busyId === report.id;
            return (
              <li key={report.id} className="mod-card">
                <div className="mod-card__top">
                  <span className={`mod-badge mod-badge--${report.status.toLowerCase()}`}>{report.status}</span>
                  <span className="mod-badge mod-badge--reason">{report.reason}</span>
                  <time dateTime={report.createdAt}>{formatMessageTime(report.createdAt)}</time>
                </div>
                <blockquote className="mod-card__quote">
                  <strong>{report.messageSenderUsername || 'Member'}: </strong>
                  {report.messagePreview || '(message unavailable)'}
                </blockquote>
                {report.details && <p className="mod-card__details">Reporter note: {report.details}</p>}
                {report.resolutionNote && (
                  <p className="mod-card__resolution">Resolution: {report.resolutionNote}</p>
                )}
                {!terminal && (
                  <div className="mod-card__controls">
                    <input
                      type="text"
                      className="chat-report-form__field"
                      placeholder="Optional resolution note…"
                      value={notes[report.id] || ''}
                      onChange={(e) => setNotes((prev) => ({ ...prev, [report.id]: e.target.value }))}
                      disabled={busy}
                    />
                    <div className="mod-card__actions">
                      {report.status === 'OPEN' && (
                        <button
                          type="button"
                          className="pill-button pill-button--outline"
                          disabled={busy}
                          onClick={() => act(report.id, 'UNDER_REVIEW')}
                        >
                          Mark under review
                        </button>
                      )}
                      <button
                        type="button"
                        className="pill-button"
                        disabled={busy}
                        onClick={() => act(report.id, 'ACTIONED', true)}
                      >
                        Action & delete message
                      </button>
                      <button
                        type="button"
                        className="pill-button pill-button--outline"
                        disabled={busy}
                        onClick={() => act(report.id, 'DISMISSED', false)}
                      >
                        Dismiss
                      </button>
                    </div>
                  </div>
                )}
              </li>
            );
          })}
        </ul>
      )}
    </main>
  );
}
