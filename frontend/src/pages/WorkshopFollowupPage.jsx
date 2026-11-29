import { useCallback, useState } from 'react';
import { Link, useParams } from 'react-router-dom';
import { useReadCache, useReadQuery } from '../context/readQueries';
import OperationError from '../components/common/OperationError';
import { workshopFollowupService } from '../services/workshopFollowupService';
import './studentExperience.css';
import './workshopPlanning.css';
import './workshopFollowup.css';

function FeedbackForm({ registrationId, feedback, onSaved, onEdit }) {
    const [busy, setBusy] = useState(false);
    const [error, setError] = useState('');

    async function submit(event) {
        event.preventDefault();
        const fields = new FormData(event.currentTarget);
        onEdit();
        setError('');
        setBusy(true);
        try {
            await workshopFollowupService.submit(registrationId, {
                satisfaction: Number(fields.get('satisfaction')),
                contentRating: Number(fields.get('contentRating')),
                comment: fields.get('comment'),
            });
            onSaved();
        } catch (failure) {
            setError(failure.message || 'Couldn’t save feedback.');
        } finally {
            setBusy(false);
        }
    }

    return (
        <form className="workshop-followup-form" onSubmit={submit} onChange={onEdit}>
            <fieldset disabled={busy}>
                {[
                    ['satisfaction', 'How satisfied were you?', feedback?.satisfaction],
                    ['contentRating', 'How useful was the content?', feedback?.contentRating],
                ].map(([name, label, rating]) => (
                    <label key={name}>
                        {label}
                        <select name={name} defaultValue={rating ?? ''} required>
                            <option value="" disabled>Select a rating</option>
                            {[1, 2, 3, 4, 5].map((value) => (
                                <option key={value} value={value}>{value}{value === 1 ? ' — Lowest' : value === 5 ? ' — Highest' : ''}</option>
                            ))}
                        </select>
                    </label>
                ))}
                <label>Comments (optional)
                    <textarea name="comment" rows={4} maxLength={1000} defaultValue={feedback?.comment ?? ''} />
                </label>
                <button type="submit" className="student-button student-button--primary">{busy ? 'Saving…' : 'Save feedback'}</button>
            </fieldset>
            {error && <p className="student-notice student-notice--error" role="alert">{error}</p>}
        </form>
    );
}

export default function WorkshopFollowupPage() {
    const { registrationId } = useParams();
    const cache = useReadCache();
    const read = useCallback(() => workshopFollowupService.get(registrationId), [registrationId]);
    const { data, error, loading, retry } = useReadQuery('workshopFollowup', [registrationId], read);
    const [downloading, setDownloading] = useState(false);
    const [downloadError, setDownloadError] = useState('');
    const [savedRegistration, setSavedRegistration] = useState(null);

    async function download() {
        setDownloading(true);
        setDownloadError('');
        try {
            const file = await workshopFollowupService.certificate(registrationId);
            const url = URL.createObjectURL(file);
            const link = document.createElement('a');
            link.href = url;
            link.download = `unihub-certificate-${registrationId}.pdf`;
            document.body.append(link);
            link.click();
            link.remove();
            window.setTimeout(() => URL.revokeObjectURL(url), 1000);
        } catch {
            setDownloadError('Couldn’t download the certificate. Refresh its status and try again.');
        } finally {
            setDownloading(false);
        }
    }

    return (
        <section className="student-experience" aria-labelledby="workshop-followup-title">
            <header className="workshop-catalog-header">
                <div>
                    <h1 id="workshop-followup-title">Workshop follow-up</h1>
                    {data && <p>{data.workshopTitle}</p>}
                </div>
                <Link className="student-button" to="/registration-history">Booking history</Link>
            </header>
            <div className="student-section workshop-followup-grid" aria-busy={loading}>
                {loading && <p role="status">Loading workshop follow-up…</p>}
                <OperationError error={error} message="Couldn’t load workshop follow-up." onRetry={retry} />
                {data && (
                    <>
                        <section className="upcoming-workshop" aria-label="Workshop feedback">
                            <h2>Give feedback</h2>
                            {data.feedbackOpen ? <FeedbackForm registrationId={registrationId} feedback={data.feedback} key={registrationId}
                                onSaved={() => {
                                    setSavedRegistration(registrationId);
                                    cache.invalidate('workshopFollowup');
                                }} onEdit={() => setSavedRegistration(null)} />
                                : <p>{data.feedback ? 'Feedback submitted. The response window is closed.'
                                    : data.checkedIn ? 'The feedback form is currently closed.' : 'Feedback opens after a confirmed check-in and the workshop ends.'}</p>}
                            {savedRegistration === registrationId && <p className="student-notice" role="status">Feedback saved.</p>}
                        </section>
                        <section className="upcoming-workshop" aria-label="Attendance certificate">
                            <h2>Attendance certificate</h2>
                            {data.certificateStatus === 'VALID' ? (
                                <button type="button" className="student-button student-button--primary"
                                    disabled={downloading} onClick={() => void download()}>Download certificate (PDF)</button>
                            ) : <p>{data.certificateStatus === 'REVOKED' ? 'This certificate was revoked.'
                                : data.checkedIn ? 'Your certificate has not been issued yet.' : 'A confirmed check-in is required.'}</p>}
                            {downloadError && <p className="student-notice student-notice--error" role="alert">{downloadError}</p>}
                            <button type="button" className="student-button" onClick={retry}>Refresh status</button>
                        </section>
                    </>
                )}
            </div>
        </section>
    );
}
