import { useCallback, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import axiosClient from '../api/axiosClient';
import OperationError from '../components/common/OperationError';
import { useReadCache, useReadQuery } from '../context/readQueries';
import { formatDateTime } from '../utils/workshopDisplay';
import './studentExperience.css';
import './workshopPlanning.css';
import './workshopFollowup.css';

export default function WorkshopStaffPage() {
    const { workshopId } = useParams();
    const base = `/admin/workshops/${workshopId}`;
    const cache = useReadCache();
    const [staffAfter, setStaffAfter] = useState(0);
    const [handoffBefore, setHandoffBefore] = useState(null);
    const [candidates, setCandidates] = useState(null);
    const [decision, setDecision] = useState(null);
    const [busy, setBusy] = useState(false);
    const [actionError, setActionError] = useState('');
    const readStaff = useCallback(() => axiosClient.get(`${base}/staff`, { params: { after: staffAfter } }), [base, staffAfter]);
    const readHandoffs = useCallback(() => axiosClient.get(`${base}/checkin-handoffs`, {
        params: { before: handoffBefore || undefined },
    }), [base, handoffBefore]);
    const staff = useReadQuery('workshopStaff', [workshopId, staffAfter], readStaff);
    const handoffs = useReadQuery('workshopHandoffs', [workshopId, handoffBefore], readHandoffs);

    async function run(operation) {
        setBusy(true);
        setActionError('');
        try {
            await operation();
        } catch (failure) {
            setActionError(failure.message || 'Couldn’t update workshop staffing.');
        } finally {
            setBusy(false);
        }
    }

    function updateStaff(operation) {
        return run(async () => {
            await operation();
            setStaffAfter(0);
            cache.invalidate('workshopStaff', 'workshopAudit', 'checkinWorkshops');
        });
    }

    function search(event) {
        event.preventDefault();
        const q = String(new FormData(event.currentTarget).get('q')).trim();
        if (q.length >= 2) {
            setCandidates(null);
            void run(async () => setCandidates(await axiosClient.get(`${base}/staff/candidates`, { params: { q } })));
        }
    }

    function review(event) {
        event.preventDefault();
        const reason = String(new FormData(event.currentTarget).get('reason')).trim();
        if (!reason) {
            setActionError('Enter a reason for this decision.');
            return;
        }
        void run(async () => {
            await axiosClient.put(`${base}/checkin-handoffs/${decision.id}/decision`, { decision: decision.kind, reason });
            setDecision(null);
            cache.invalidate('workshopHandoffs', 'workshopAudit', 'attendances');
        });
    }

    const active = new Set(staff.data?.assignments.filter((entry) => !entry.revokedAt && entry.accountActive)
        .map((entry) => entry.staffId));

    return (
        <section className="student-experience" aria-labelledby="staffing-title">
            <header className="workshop-catalog-header">
                <div><h1 id="staffing-title">Staffing and handoffs</h1><p>Workshop #{workshopId}</p></div>
                <Link className="student-button" to="/admin">Back to workshops</Link>
            </header>
            {actionError && <p role="alert" className="student-notice student-notice--error">{actionError}</p>}
            <div className="student-section workshop-followup-grid">
                <section className="upcoming-workshop" aria-label="Staff assignments">
                    <h2>Staff assignments</h2>
                    <OperationError error={staff.error} onRetry={staff.retry} />
                    {staff.data && <>
                        <p>{staff.data.required ? 'Only assigned STAFF can download or sync check-ins.' : 'Any active STAFF can access check-in for this workshop.'}</p>
                        <button type="button" className="student-button" disabled={busy}
                            onClick={() => void updateStaff(() => axiosClient.put(`${base}/staff-policy`, { required: !staff.data.required }))}>
                            {staff.data.required ? 'Restore role-based access' : 'Require staff assignments'}
                        </button>
                        <ul className="upcoming-workshops">
                            {staff.data.assignments.map((entry) => (
                                <li key={entry.staffId} className="upcoming-workshop">
                                    <strong>{entry.staffName}</strong>
                                    <span>{entry.revokedAt ? 'Revoked' : entry.accountActive ? 'Assigned' : 'Account inactive'}</span>
                                    {!entry.revokedAt && <button type="button" className="student-button" disabled={busy}
                                        onClick={() => void updateStaff(() => axiosClient.delete(`${base}/staff/${entry.staffId}`))}>
                                        Revoke assignment
                                    </button>}
                                </li>
                            ))}
                        </ul>
                        <div className="upcoming-workshop-actions">
                            {staffAfter > 0 && <button type="button" className="student-button" onClick={() => setStaffAfter(0)}>First assignments</button>}
                            {staff.data.nextAfter && <button type="button" className="student-button" onClick={() => setStaffAfter(staff.data.nextAfter)}>More assignments</button>}
                        </div>
                    </>}
                    <form className="workshop-followup-form" onSubmit={search}>
                        <label>Find STAFF by name<input type="search" name="q" minLength={2} maxLength={100} required className="rounded-lg border p-2" /></label>
                        <button className="student-button" disabled={busy}>Search staff</button>
                    </form>
                    {candidates?.length === 0 && <p>No active STAFF match your search.</p>}
                    {candidates?.map((candidate) => (
                        <div key={candidate.id} className="upcoming-workshop-actions">
                            <span>{candidate.name} · #{candidate.id}</span>
                            <button type="button" className="student-button" disabled={busy || active.has(candidate.id)}
                                onClick={() => void updateStaff(() => axiosClient.put(`${base}/staff/${candidate.id}`))}>
                                {active.has(candidate.id) ? 'Assigned' : 'Assign staff'}
                            </button>
                        </div>
                    ))}
                </section>
                <section className="upcoming-workshop" aria-label="Offline check-in handoffs">
                    <h2>Offline check-in handoffs</h2>
                    <button type="button" className="student-button" onClick={handoffs.retry}>Refresh handoffs</button>
                    <OperationError error={handoffs.error} onRetry={handoffs.retry} />
                    {handoffs.data?.content.length === 0 && <p>No offline batches sent for review.</p>}
                    <ul className="upcoming-workshops">
                        {handoffs.data?.content.map((entry) => (
                            <li key={entry.id} className="upcoming-workshop">
                                <strong>Handoff #{entry.id} · {entry.status.toLowerCase()}</strong>
                                <p>{entry.staffName} · {formatDateTime(entry.submittedAt)}</p>
                                <p>{entry.matchedScans} of {entry.totalScans} scans matched confirmed tickets when submitted.</p>
                                {entry.status === 'PENDING' && <div className="upcoming-workshop-actions">
                                    <button type="button" className="student-button" disabled={busy}
                                        onClick={() => setDecision({ id: entry.id, kind: 'APPROVE' })}>Approve handoff</button>
                                    <button type="button" className="student-button" disabled={busy}
                                        onClick={() => setDecision({ id: entry.id, kind: 'REJECT' })}>Reject handoff</button>
                                </div>}
                                {decision?.id === entry.id && entry.status === 'PENDING' && (
                                    <form className="workshop-followup-form" onSubmit={review} key={decision.kind}>
                                        <label>Reason to {decision.kind.toLowerCase()}<textarea name="reason" rows={2} maxLength={300} required /></label>
                                        <div className="upcoming-workshop-actions">
                                            <button className="student-button student-button--primary" disabled={busy}>Confirm {decision.kind.toLowerCase()}</button>
                                            <button type="button" className="student-button" disabled={busy} onClick={() => setDecision(null)}>Cancel</button>
                                        </div>
                                    </form>
                                )}
                            </li>
                        ))}
                    </ul>
                    <div className="upcoming-workshop-actions">
                        {handoffBefore !== null && <button type="button" className="student-button" onClick={() => setHandoffBefore(null)}>Newest handoffs</button>}
                        {handoffs.data?.nextBefore && <button type="button" className="student-button"
                            onClick={() => setHandoffBefore(handoffs.data.nextBefore)}>Older handoffs</button>}
                    </div>
                </section>
            </div>
        </section>
    );
}
