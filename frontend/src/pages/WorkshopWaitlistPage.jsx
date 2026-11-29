import { useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import OperationError from '../components/common/OperationError';
import PaginationControl from '../components/common/PaginationControl';
import { useReadCache, useReadQuery } from '../context/readQueries';
import workshopService from '../services/workshopService';
import { formatDateTime } from '../utils/workshopDisplay';
import './studentExperience.css';
import './workshopTickets.css';
import './workshopPlanning.css';

const PAGE_SIZE = 12;
const statusLabels = {
    WAITING: 'Waiting for a seat',
    OFFERED: 'Seat reserved',
    ACCEPTED: 'Confirmed',
    EXPIRED: 'Offer expired',
    LEFT: 'Left waitlist',
    CANCELLED: 'Closed',
};

export default function WorkshopWaitlistPage() {
    const [page, setPage] = useState(0);
    const [busy, setBusy] = useState(false);
    const [message, setMessage] = useState('');
    const [actionError, setActionError] = useState('');
    const cache = useReadCache();
    const read = useCallback(() => workshopService.getWaitlist(page, PAGE_SIZE), [page]);
    const { data, loading, error, retry } = useReadQuery('workshopWaitlist', [page], read);

    useEffect(() => {
        window.addEventListener('focus', retry);
        return () => window.removeEventListener('focus', retry);
    }, [retry]);

    async function update(item, accept) {
        setBusy(true);
        setMessage('');
        setActionError('');
        try {
            if (accept) {
                await workshopService.acceptWaitlistOffer(item.workshopId, item.id);
                setMessage('Seat confirmed. Your QR ticket is available in Upcoming.');
            } else {
                await workshopService.leaveWaitlist(item.workshopId);
                setMessage('You left the waitlist.');
            }
            cache.invalidate('workshopWaitlist', 'waitlistEntry', 'registrations', 'upcomingRegistrations',
                'workshops', 'savedWorkshops', 'workshopDetail', 'notifications');
        } catch (failure) {
            setActionError(failure.message || 'Couldn’t update your waitlist entry. Try again.');
            retry();
        } finally {
            setBusy(false);
        }
    }

    return (
        <section className="student-experience" aria-labelledby="waitlist-title">
            <header className="workshop-catalog-header">
                <div>
                    <h1 id="waitlist-title">Workshop waitlist</h1>
                    <p>Check for seat offers and confirm your seat before the deadline.</p>
                </div>
            </header>
            <nav className="workshop-planning-nav" aria-label="Registration views">
                <Link className="student-button" to="/registration-history/upcoming">Upcoming</Link>
                <Link className="student-button" to="/registration-history">Booking history</Link>
                <Link className="student-button" aria-current="page" to="/registration-history/waitlist">Waitlist</Link>
            </nav>
            <div className="student-section" aria-busy={loading || busy}>
                {message && <p role="status" className="student-notice">{message}</p>}
                {actionError && <p role="alert" className="student-notice student-notice--error">{actionError}</p>}
                <OperationError error={error} message="Couldn’t load your waitlist." onRetry={retry} />
                {loading && <p role="status" className="student-notice">Loading your waitlist…</p>}
                {data?.content.length === 0 && <p className="student-notice">Your waitlist is empty. <Link to="/workshops">Browse workshops</Link></p>}
                {data?.content.length > 0 && (
                    <>
                        <button type="button" className="student-button" onClick={retry} disabled={busy}>Refresh offers</button>
                        <ul className="upcoming-workshops">
                            {data.content.map((item) => (
                                <li key={item.id} className="upcoming-workshop">
                                    <div className="upcoming-workshop-title">
                                        <h2>{item.title}</h2>
                                        <span className="workshop-status">{statusLabels[item.status]}</span>
                                    </div>
                                    {item.status === 'OFFERED' && <p>Accept by <time dateTime={item.offerExpiresAt}>
                                        {formatDateTime(item.offerExpiresAt)}</time> (your local time).</p>}
                                    <div className="upcoming-workshop-actions">
                                        {item.status === 'OFFERED' && <button type="button" className="student-button student-button--primary"
                                            disabled={busy} onClick={() => void update(item, true)}>Accept seat</button>}
                                        {['WAITING', 'OFFERED'].includes(item.status) && <button type="button" className="student-button"
                                            disabled={busy} onClick={() => void update(item, false)}>
                                            {item.status === 'OFFERED' ? 'Decline seat' : 'Leave waitlist'}
                                        </button>}
                                        {item.status === 'ACCEPTED' && <Link className="student-button" to="/registration-history/upcoming">Open my tickets</Link>}
                                    </div>
                                </li>
                            ))}
                        </ul>
                    </>
                )}
                {data && <PaginationControl currentPage={data.page} totalPages={data.totalPages} totalElements={data.totalElements}
                    pageSize={PAGE_SIZE} onPageChange={setPage} itemLabel="workshops" />}
            </div>
        </section>
    );
}
