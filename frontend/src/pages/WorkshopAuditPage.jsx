import { useCallback, useEffect, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import OperationError from '../components/common/OperationError';
import { useReadQuery } from '../context/readQueries';
import adminWorkshopService from '../services/adminWorkshopService';
import { formatDateTime } from '../utils/workshopDisplay';
import './studentExperience.css';
import './workshopPlanning.css';

const labels = {
    SCHEDULE_UPDATED: 'Schedule or room changed',
    WORKSHOP_PUBLISHED: 'Workshop published',
    WORKSHOP_CANCELLED: 'Workshop cancelled',
    ATTENDANCE_EXPORTED: 'Attendance CSV exported',
    SANDBOX_REFUND_REQUESTED: 'Sandbox refund requested',
    SANDBOX_REFUND_OUTCOME: 'Sandbox refund outcome recorded',
    CERTIFICATE_REVOKED: 'Certificate revoked',
    STAFF_ASSIGNED: 'Staff assigned',
    STAFF_REVOKED: 'Staff assignment revoked',
    STAFF_POLICY_CHANGED: 'Staff access policy changed',
    CHECKIN_HANDOFF_SUBMITTED: 'Offline check-ins sent for review',
    CHECKIN_HANDOFF_DECIDED: 'Offline check-in handoff reviewed',
};

export default function WorkshopAuditPage() {
    const { workshopId } = useParams();
    const [before, setBefore] = useState(null);
    const read = useCallback(() => adminWorkshopService.auditLog(workshopId, before), [workshopId, before]);
    const { data, loading, error, retry } = useReadQuery('workshopAudit', [workshopId, before], read);

    useEffect(() => {
        // Events may have been committed on other admin pages or by another administrator.
        retry();
    }, [retry]);

    return (
        <section className="student-experience" aria-labelledby="workshop-audit-title">
            <header className="workshop-catalog-header">
                <div>
                    <h1 id="workshop-audit-title">Workshop activity log</h1>
                    <p>Workshop #{workshopId}</p>
                </div>
                <Link className="student-button" to="/admin">Back to workshops</Link>
            </header>
            <div className="student-section" aria-busy={loading}>
                <button type="button" className="student-button" onClick={retry}>Refresh log</button>
                {loading && <p role="status">Loading activity…</p>}
                <OperationError error={error} message="Couldn’t load the activity log." onRetry={retry} />
                {data?.content.length === 0 && <p className="student-notice">No activity recorded yet.</p>}
                {data?.content.length > 0 && (
                    <ol className="upcoming-workshops">
                        {data.content.map((event) => (
                            <li className="upcoming-workshop" key={event.id}>
                                <div className="upcoming-workshop-title">
                                    <h2>{labels[event.action] ?? event.action}</h2>
                                    <time dateTime={event.occurredAt}>{formatDateTime(event.occurredAt)}</time>
                                </div>
                                <dl className="registration-facts">
                                    <div><dt>By</dt><dd>{event.actorName || (event.actorId ? `Account #${event.actorId}` : 'System')}</dd></div>
                                    <div><dt>Target ID</dt><dd>{event.targetId}</dd></div>
                                    <div><dt>Request ID</dt><dd>{event.requestId || '—'}</dd></div>
                                </dl>
                                {event.detail && <p>{event.detail}</p>}
                            </li>
                        ))}
                    </ol>
                )}
                <nav className="upcoming-workshop-actions" aria-label="Audit pages">
                    {before !== null && <button type="button" className="student-button" onClick={() => setBefore(null)}>Newest events</button>}
                    {data?.nextBefore != null && <button type="button" className="student-button"
                        onClick={() => setBefore(data.nextBefore)}>Older events</button>}
                </nav>
            </div>
        </section>
    );
}
