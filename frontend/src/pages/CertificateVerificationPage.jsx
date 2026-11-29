import { useEffect, useState } from 'react';
import { useParams } from 'react-router-dom';
import { workshopFollowupService } from '../services/workshopFollowupService';

function Verification({ code }) {
    const [result, setResult] = useState(null);

    useEffect(() => {
        const request = new AbortController();
        workshopFollowupService.verify(code, request.signal).then(
            (data) => setResult({ data }),
            (failure) => {
                if (!request.signal.aborted) setResult({ unavailable: failure.status === 404 || failure.status === 400 });
            },
        );
        return () => request.abort();
    }, [code]);

    if (!result) return <p role="status">Checking certificate…</p>;
    if (!result.data) return <p role="alert">{result.unavailable
        ? 'Certificate not found.' : 'Verification is temporarily unavailable. Reload to try again.'}</p>;
    const { status, workshopTitle, issuer, issuedOn } = result.data;
    return (
        <>
            <p role="status" className={status === 'VALID' ? 'auth-feedback auth-feedback--success' : 'auth-feedback'}>
                {status === 'VALID' ? 'Certificate valid' : 'Certificate revoked'}
            </p>
            <dl>
                <dt>Workshop</dt><dd>{workshopTitle}</dd>
                <dt>Issuer</dt><dd>{issuer}</dd>
                <dt>Issued on</dt><dd><time dateTime={issuedOn}>{issuedOn}</time></dd>
            </dl>
        </>
    );
}

export default function CertificateVerificationPage() {
    const { code } = useParams();
    return (
        <section className="auth-content" aria-labelledby="verification-title">
            <h1 id="verification-title" className="auth-title">Verify a certificate</h1>
            {/^[a-f0-9]{8}-(?:[a-f0-9]{4}-){3}[a-f0-9]{12}$/i.test(code)
                ? <Verification key={code} code={code} /> : <p role="alert">Certificate not found.</p>}
        </section>
    );
}
