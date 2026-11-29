import { useCallback, useState } from 'react';
import axiosClient from '../api/axiosClient';
import DeferredContent from '../components/common/DeferredContent';
import OperationError from '../components/common/OperationError';
import { useReadQuery } from '../context/readQueries';

const STATUSES = {
    ALL: 'All deliveries', QUEUED: 'Queued', SENDING: 'Sending', SUBMITTED: 'Accepted by SMTP',
    FAILED: 'Failed', DELIVERY_UNKNOWN: 'Uncertain outcome', EXPIRED: 'Expired',
};
const SIZE = 25;
const timestamps = new Intl.DateTimeFormat(undefined, { dateStyle: 'short', timeStyle: 'short' });

export default function AdminEmailPage() {
    const [status, setStatus] = useState('ALL');
    const [page, setPage] = useState(0);
    const read = useCallback(() => axiosClient.get('/admin/email-deliveries', {
        params: { status, page, size: SIZE },
    }), [status, page]);
    const { data, error, loading, retry } = useReadQuery('emailDeliveries', [status, page], read);

    return (
        <section className="mx-auto max-w-5xl space-y-4 p-4 sm:p-6" aria-labelledby="email-deliveries">
            <h1 className="text-3xl font-bold" id="email-deliveries">Email deliveries</h1>
            <div className="flex flex-wrap items-end gap-3">
                <label className="grid gap-1 text-sm font-semibold">
                    Delivery status
                    <select className="rounded-lg border border-gray-300 p-2" value={status} onChange={(event) => {
                        setStatus(event.target.value);
                        setPage(0);
                    }}>
                        {Object.entries(STATUSES).map(([value, label]) => <option key={value} value={value}>{label}</option>)}
                    </select>
                </label>
                <button type="button" className="rounded-lg border border-indigo-300 px-4 py-2 text-indigo-700" onClick={retry}>
                    Refresh
                </button>
            </div>
            {loading && <DeferredContent />}
            <OperationError error={error} message="Couldn’t load email deliveries." onRetry={retry} />
            {data?.length === 0 && <p>No deliveries match this filter.</p>}
            <ul className="space-y-3">
                {data?.map((delivery) => (
                    <li className="rounded-xl border border-gray-200 bg-white p-4" key={`${delivery.type}:${delivery.reference}`}>
                        <div className="flex flex-wrap items-baseline justify-between gap-2">
                            <h2 className="font-bold">{delivery.type === 'PASSWORD_RESET' ? 'Password reset' : 'Workshop notification'}</h2>
                            <p className="rounded-full bg-indigo-50 px-3 py-1 text-sm text-indigo-900">{STATUSES[delivery.status]}</p>
                        </div>
                        <p className="break-all text-sm text-gray-600"><code>{delivery.reference}</code> · {timestamps.format(new Date(delivery.createdAt))}</p>
                        {delivery.failureCode && <p className="mt-2 text-sm text-amber-900">{delivery.failureCode}</p>}
                    </li>
                ))}
            </ul>
            <div className="flex items-center gap-4 text-sm">
                <button onClick={() => setPage(page - 1)} disabled={page === 0 || loading} className="underline disabled:opacity-50">Previous</button>
                <span>Page {page + 1}</span>
                <button onClick={() => setPage(page + 1)} disabled={data?.length !== SIZE || loading} className="underline disabled:opacity-50">Next</button>
            </div>
        </section>
    );
}
