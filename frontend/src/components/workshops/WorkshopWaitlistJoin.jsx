import { useCallback, useState } from 'react';
import { Link } from 'react-router-dom';
import { useReadCache, useReadQuery } from '../../context/readQueries';
import workshopService from '../../services/workshopService';

export default function WorkshopWaitlistJoin({ workshopId }) {
    const cache = useReadCache();
    const read = useCallback(() => workshopService.getWaitlistEntry(workshopId), [workshopId]);
    const { data, loading, error, retry } = useReadQuery('waitlistEntry', [workshopId], read);
    const [joining, setJoining] = useState(false);
    const [joinError, setJoinError] = useState('');
    const active = ['WAITING', 'OFFERED'].includes(data?.status);

    async function join() {
        setJoining(true);
        setJoinError('');
        try {
            await workshopService.joinWaitlist(workshopId);
            cache.invalidate('waitlistEntry', 'workshopWaitlist', 'notifications', 'workshops', 'savedWorkshops', 'workshopDetail');
        } catch (failure) {
            setJoinError(failure.message || 'Couldn’t join the waitlist. Refresh and try again.');
        } finally {
            setJoining(false);
        }
    }

    return (
        <section className="workshop-waitlist-callout" aria-label="Workshop waitlist" aria-busy={loading || joining}>
            <p>{active ? 'You’re on the waitlist. Open it to check for a seat offer.'
                : 'Join the waitlist to get a notification when a seat is reserved for you.'}</p>
            {joinError && <p role="alert" className="student-notice student-notice--error">{joinError}</p>}
            <div className="upcoming-workshop-actions">
                {error && <button type="button" className="student-button" onClick={retry}>Reload waitlist status</button>}
                {!active && !error && <button type="button" className="student-button student-button--primary"
                    disabled={loading || joining} onClick={() => void join()}>{joining ? 'Joining…' : 'Join waitlist'}</button>}
                <Link className="student-button" to="/registration-history/waitlist">My waitlist</Link>
            </div>
        </section>
    );
}
