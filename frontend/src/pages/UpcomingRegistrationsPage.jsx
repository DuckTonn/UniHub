import { lazy, Suspense, useCallback, useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import DeferredContent from '../components/common/DeferredContent';
import OperationError from '../components/common/OperationError';
import PaginationControl from '../components/common/PaginationControl';
import { useReadCache, useReadQuery } from '../context/readQueries';
import { useAuth } from '../context/AuthContext';
import workshopService from '../services/workshopService';
import './studentExperience.css';
import './workshopTickets.css';
import './workshopPlanning.css';

const Ticket = lazy(() => import('../components/workshops/WorkshopTicketDialog'));
const PAGE_SIZE = 12;
const campusTime = new Intl.DateTimeFormat('en-GB', {
    dateStyle: 'medium', timeStyle: 'short', timeZone: 'Asia/Ho_Chi_Minh',
});

export default function UpcomingRegistrationsPage() {
    const { user } = useAuth();
    const cache = useReadCache();
    const [page, setPage] = useState(0);
    const [ticket, setTicket] = useState(null);
    const [downloadId, setDownloadId] = useState(null);
    const [downloadError, setDownloadError] = useState('');
    const [withdrawTarget, setWithdrawTarget] = useState(null);
    const [withdrawing, setWithdrawing] = useState(false);
    const [withdrawError, setWithdrawError] = useState('');
    const [now, setNow] = useState(Date.now);
    const read = useCallback(() => workshopService.getUpcoming(page, PAGE_SIZE), [page]);
    const { data, loading, error, retry } = useReadQuery('upcomingRegistrations', [page, PAGE_SIZE], read);

    useEffect(() => {
        window.addEventListener('focus', retry);
        const timer = window.setInterval(() => setNow(Date.now()), 5000);
        return () => {
            window.removeEventListener('focus', retry);
            window.clearInterval(timer);
        };
    }, [retry]);

    async function download(registrationId) {
        setDownloadId(registrationId);
        setDownloadError('');
        try {
            const file = await workshopService.getCalendar(registrationId);
            const url = URL.createObjectURL(file);
            const link = document.createElement('a');
            link.href = url;
            link.download = `unihub-workshop-${registrationId}.ics`;
            document.body.append(link);
            link.click();
            link.remove();
            window.setTimeout(() => URL.revokeObjectURL(url), 1000);
        } catch {
            setDownloadError('Couldn’t download this calendar file. Refresh and try again.');
        } finally {
            setDownloadId(null);
        }
    }

    const currentTicket = ticket && data?.content.find((item) =>
        item.registrationId === ticket.registrationId && item.status === 'SUCCESS' && item.qrCode);

    async function withdraw() {
        setWithdrawing(true);
        setWithdrawError('');
        try {
            await workshopService.withdrawFreeRegistration(withdrawTarget.registrationId);
            setWithdrawTarget(null);
            if (page > 0 && data?.content.length === 1) setPage(page - 1);
            cache.invalidate('upcomingRegistrations', 'registrations', 'workshopWaitlist', 'waitlistEntry',
                'workshops', 'savedWorkshops', 'workshopDetail');
        } catch (failure) {
            setWithdrawError(failure.message || 'Couldn’t cancel this booking. Try again.');
        } finally {
            setWithdrawing(false);
        }
    }

    return (
        <section className="student-experience" aria-labelledby="upcoming-title">
            <header className="workshop-catalog-header">
                <div>
                    <h1 id="upcoming-title">Upcoming workshops</h1>
                    <p>Find your room, open your ticket or add a workshop to your calendar.</p>
                </div>
            </header>
            <nav className="workshop-planning-nav" aria-label="Registration views">
                <Link className="student-button" aria-current="page" to="/registration-history/upcoming">Upcoming</Link>
                <Link className="student-button" to="/registration-history">Booking history</Link>
                {user?.role === 'STUDENT' && <Link className="student-button" to="/registration-history/waitlist">Waitlist</Link>}
            </nav>
            <div className="student-section" aria-busy={loading}>
                {loading && <DeferredContent />}
                <OperationError error={error} message="Couldn’t load upcoming workshops." onRetry={retry} />
                {downloadError && <p role="alert" className="student-notice student-notice--error">{downloadError}</p>}
                {data?.content.length === 0 && <p className="student-notice">You have no confirmed workshops coming up.</p>}
                {data?.content.length > 0 && (
                    <>
                        <p className="workshop-planning-note">Times are shown in campus time (ICT). If the schedule changes, download the calendar file again.</p>
                        <ul className="upcoming-workshops">
                            {data.content.map((item) => (
                                <li key={item.registrationId} className="upcoming-workshop">
                                    <div className="upcoming-workshop-title">
                                        <h2>{item.title}</h2>
                                        <span className="workshop-status">{item.status === 'CANCELLED' ? 'Cancelled' : 'Confirmed'}</span>
                                    </div>
                                    <p><time dateTime={item.startTime}>{campusTime.format(new Date(item.startTime))}</time>
                                        {' – '}<time dateTime={item.endTime}>{campusTime.format(new Date(item.endTime))}</time></p>
                                    <p>{item.roomName || 'Room TBA'}</p>
                                    {item.status !== 'CANCELLED' && (
                                        <div className="upcoming-workshop-actions">
                                            {item.qrCode && <button type="button" className="student-button student-button--primary"
                                                aria-label={`Show QR code for ${item.title}`} onClick={() => setTicket(item)}>Open ticket</button>}
                                            <button type="button" className="student-button" disabled={downloadId !== null}
                                                onClick={() => void download(item.registrationId)}>
                                                {downloadId === item.registrationId ? 'Downloading…' : 'Download .ics'}
                                            </button>
                                            {item.layoutMapUrl?.startsWith('https://') && (
                                                <a className="student-button" href={item.layoutMapUrl} target="_blank" rel="noreferrer">Seat map</a>
                                            )}
                                            {user?.role === 'STUDENT' && Date.parse(item.freeBookingCancellableUntil) > now
                                                && <button type="button" className="student-button" disabled={withdrawing}
                                                    aria-expanded={withdrawTarget?.registrationId === item.registrationId}
                                                    onClick={() => setWithdrawTarget(item)}>Cancel booking</button>}
                                        </div>
                                    )}
                                    {withdrawTarget?.registrationId === item.registrationId && (
                                        <section className="workshop-waitlist-callout" aria-label="Confirm booking cancellation">
                                            <p>Cancel this booking? Your QR ticket will stop working and the seat will be released.</p>
                                            {withdrawError && <p role="alert" className="student-notice student-notice--error">{withdrawError}</p>}
                                            <div className="upcoming-workshop-actions">
                                                <button type="button" className="student-button" disabled={withdrawing}
                                                    onClick={() => { setWithdrawTarget(null); setWithdrawError(''); }}>Keep booking</button>
                                                <button type="button" className="student-button student-button--primary" disabled={withdrawing}
                                                    onClick={() => void withdraw()}>{withdrawing ? 'Cancelling…' : 'Confirm cancellation'}</button>
                                            </div>
                                        </section>
                                    )}
                                </li>
                            ))}
                        </ul>
                    </>
                )}
                {data && <PaginationControl currentPage={data.page} totalPages={data.totalPages} totalElements={data.totalElements}
                    pageSize={PAGE_SIZE} onPageChange={setPage} itemLabel="workshops" />}
            </div>
            <Suspense fallback={<DeferredContent />}>
                {currentTicket && <Ticket workshopTitle={currentTicket.title} qrCode={currentTicket.qrCode} onClose={() => setTicket(null)} />}
            </Suspense>
        </section>
    );
}
