import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useReadCache, useReadQuery } from '../context/readQueries';
import OperationError from '../components/common/OperationError';
import { workshopFollowupService } from '../services/workshopFollowupService';
import './studentExperience.css';
import './workshopPlanning.css';
import './workshopFollowup.css';

export default function AdminWorkshopFollowupPage() {
    const { workshopId } = useParams();
    const cache = useReadCache();
    const [after, setAfter] = useState(0);
    const [target, setTarget] = useState(null);
    const [busy, setBusy] = useState(false);
    const [actionError, setActionError] = useState('');
    const readCertificates = useCallback(() => workshopFollowupService.certificates(workshopId, after), [workshopId, after]);
    const readSummary = useCallback(() => workshopFollowupService.summary(workshopId), [workshopId]);
    const { data, error, loading, retry } = useReadQuery('issuedCertificates', [workshopId, after], readCertificates);
    const summary = useReadQuery('workshopFeedbackSummary', [workshopId], readSummary);
    const pending = data?.job?.status === 'PENDING';

    useEffect(() => {
        if (!pending) return undefined;
        const timer = window.setTimeout(retry, 4000);
        return () => window.clearTimeout(timer);
    }, [pending, retry]);

    async function update(operation) {
        setBusy(true);
        setActionError('');
        try {
            await operation();
            setTarget(null);
            cache.invalidate('issuedCertificates');
        } catch (failure) {
            setActionError(failure.message || 'Couldn’t update certificates.');
        } finally {
            setBusy(false);
        }
    }

    return (
        <section className="student-experience" aria-labelledby="admin-followup-title">
            <header className="workshop-catalog-header">
                <h1 id="admin-followup-title">Workshop follow-up</h1>
                <Link className="student-button" to="/admin">Back to workshops</Link>
            </header>
            <div className="student-section workshop-followup-grid">
                <section className="upcoming-workshop" aria-label="Feedback summary">
                    <h2>Feedback summary</h2>
                    {summary.loading && <p role="status">Loading summary…</p>}
                    <OperationError error={summary.error} message="Couldn’t load feedback summary." onRetry={summary.retry} />
                    {summary.data?.suppressed && <p>The summary is available after at least five responses.</p>}
                    {summary.data && !summary.data.suppressed && <dl className="registration-facts">
                        <div><dt>Responses</dt><dd>{summary.data.responses}</dd></div>
                        <div><dt>Satisfaction</dt><dd>{summary.data.satisfaction} / 5</dd></div>
                        <div><dt>Content usefulness</dt><dd>{summary.data.contentRating} / 5</dd></div>
                    </dl>}
                </section>
                <section className="upcoming-workshop" aria-label="Issue certificates">
                    <h2>Attendance certificates</h2>
                    <p>Issue certificates after the check-in reconciliation window. Run again to include any later Android syncs.</p>
                    <div className="upcoming-workshop-actions">
                        <button type="button" className="student-button student-button--primary" disabled={busy || loading || pending}
                            onClick={() => void update(() => workshopFollowupService.issue(workshopId))}>
                            {data?.job?.status === 'FAILED' ? 'Retry issuance' : 'Issue certificates'}
                        </button>
                        <button type="button" className="student-button" onClick={retry}>Refresh certificates</button>
                    </div>
                    {data?.job && <p role="status">{{
                        PENDING: 'Issuance queued…', FAILED: 'Issuance failed. You can retry.',
                        COMPLETED: `Last run issued ${data.job.issuedCount} new certificate(s).`,
                    }[data.job.status]}</p>}
                    {actionError && <p className="student-notice student-notice--error" role="alert">{actionError}</p>}
                    <OperationError error={error} message="Couldn’t load issued certificates." onRetry={retry} />
                    {data && <ul className="upcoming-workshops">
                        {data.content.map((entry) => (
                            <li className="upcoming-workshop" key={entry.registrationId}>
                                <strong>{entry.recipientName}</strong>
                                <span>{entry.revoked ? 'Revoked' : 'Valid'} · {entry.issuedOn}</span>
                                {!entry.revoked && target !== entry.registrationId && <button type="button" className="student-button"
                                    disabled={busy} onClick={() => setTarget(entry.registrationId)}>Revoke certificate</button>}
                                {target === entry.registrationId && <form className="workshop-followup-form" onSubmit={(event) => {
                                    event.preventDefault();
                                    const reason = String(new FormData(event.currentTarget).get('reason')).trim();
                                    if (reason) void update(() => workshopFollowupService.revoke(workshopId, entry.registrationId, reason));
                                    else setActionError('Enter a reason for revoking this certificate.');
                                }}>
                                    <label>Revocation reason <textarea name="reason" required maxLength={300} rows={2} /></label>
                                    <div className="upcoming-workshop-actions">
                                        <button className="student-button student-button--primary" disabled={busy}>Confirm revocation</button>
                                        <button type="button" className="student-button" disabled={busy} onClick={() => setTarget(null)}>Keep certificate</button>
                                    </div>
                                </form>}
                            </li>
                        ))}
                    </ul>}
                    <div className="upcoming-workshop-actions">
                        {after > 0 && <button type="button" className="student-button" onClick={() => setAfter(0)}>First page</button>}
                        {data?.next && <button type="button" className="student-button" onClick={() => setAfter(data.next)}>Next page</button>}
                    </div>
                </section>
            </div>
        </section>
    );
}
