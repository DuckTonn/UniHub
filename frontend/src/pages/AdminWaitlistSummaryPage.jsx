import { useCallback } from 'react';
import { Link, useParams } from 'react-router-dom';
import OperationError from '../components/common/OperationError';
import { useReadQuery } from '../context/readQueries';
import adminWorkshopService from '../services/adminWorkshopService';
import './studentExperience.css';
import './workshopTickets.css';

const metrics = [
    ['waiting', 'Waiting'],
    ['activeOffers', 'Active offers'],
    ['acceptedOffers', 'Accepted offers'],
    ['expiredOffers', 'Expired offers'],
];

export default function AdminWaitlistSummaryPage() {
    const { workshopId } = useParams();
    const read = useCallback(() => adminWorkshopService.getWaitlistSummary(workshopId), [workshopId]);
    const { data, loading, error, retry } = useReadQuery('adminWaitlistSummary', [workshopId], read);

    return (
        <section className="student-experience" aria-labelledby="waitlist-summary-title">
            <header className="workshop-catalog-header">
                <div>
                    <h1 id="waitlist-summary-title">Waitlist statistics</h1>
                    <p>Workshop #{workshopId}</p>
                </div>
                <Link className="student-button" to="/admin">Back to workshops</Link>
            </header>
            <section className="student-section" aria-labelledby="waitlist-totals-title" aria-busy={loading}>
                <h2 id="waitlist-totals-title">Waitlist totals</h2>
                <button type="button" className="student-button" onClick={retry} disabled={loading}>Refresh totals</button>
                {loading && <p role="status">Loading waitlist totals…</p>}
                <OperationError error={error} message="Couldn’t load the waitlist totals." onRetry={retry} />
                {data && (
                    <dl className="registration-facts" aria-live="polite">
                        {metrics.map(([key, label]) => (
                            <div key={key}><dt>{label}</dt><dd>{data[key]}</dd></div>
                        ))}
                    </dl>
                )}
            </section>
        </section>
    );
}
