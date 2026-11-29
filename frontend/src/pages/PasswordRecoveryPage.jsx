import { useEffect, useState } from 'react';
import { Link } from 'react-router-dom';
import PasswordField from '../components/common/PasswordField';
import { useAuth } from '../context/AuthContext';
import authService from '../services/authService';

export function ForgotPasswordPage() {
    const [email, setEmail] = useState('');
    const [pending, setPending] = useState(false);
    const [sent, setSent] = useState(false);
    const [error, setError] = useState('');

    async function submit(event) {
        event.preventDefault();
        setPending(true);
        setError('');
        try {
            await authService.requestPasswordReset(email.trim());
            setSent(true);
        } catch (failure) {
            setError(failure.message);
        } finally {
            setPending(false);
        }
    }

    return (
        <section className="auth-content" aria-labelledby="forgot-title">
            <h1 className="auth-title" id="forgot-title">Forgot your password?</h1>
            <p className="auth-intro">Enter the email address you use for UniHub.</p>
            {error && <p className="auth-feedback" role="alert">{error}</p>}
            {sent ? <p className="auth-feedback auth-feedback--success" role="status">
                If the address matches an active account, we’ll send a reset link. It expires after 30 minutes.
            </p> : (
                <form className="auth-form" onSubmit={submit} aria-busy={pending}>
                    <div>
                        <label htmlFor="recovery-email">Email address</label>
                        <input id="recovery-email" type="email" autoComplete="email" maxLength={100} required
                            value={email} onChange={(event) => setEmail(event.target.value)} />
                    </div>
                    <button className="auth-submit" type="submit" disabled={pending}>
                        {pending ? 'Sending…' : 'Send reset link'}
                    </button>
                </form>
            )}
            <p className="auth-switch"><Link to="/login">Back to sign in</Link></p>
        </section>
    );
}

export function ResetPasswordPage() {
    const [token, setToken] = useState(() => new URLSearchParams(window.location.hash.slice(1)).get('token'));
    const [password, setPassword] = useState('');
    const [confirmation, setConfirmation] = useState('');
    const [pending, setPending] = useState(false);
    const [completed, setCompleted] = useState(false);
    const [error, setError] = useState('');
    const { logout } = useAuth();
    const validLink = /^[A-Za-z0-9_-]{43}$/.test(token ?? '');

    useEffect(() => {
        if (window.location.hash) {
            window.history.replaceState(window.history.state, '', window.location.pathname + window.location.search);
        }
    }, []);

    async function submit(event) {
        event.preventDefault();
        if (password !== confirmation) {
            setError('The passwords do not match.');
            return;
        }
        setPending(true);
        setError('');
        try {
            await authService.resetPassword(token, password);
            logout();
            setToken(null);
            setPassword('');
            setConfirmation('');
            setCompleted(true);
        } catch (failure) {
            setError(failure.message);
        } finally {
            setPending(false);
        }
    }

    return (
        <section className="auth-content" aria-labelledby="reset-title">
            <h1 className="auth-title" id="reset-title">Choose a new password</h1>
            {completed && <p className="auth-feedback auth-feedback--success" role="status">Password updated. Sign in with your new password.</p>}
            {!completed && !validLink && <p className="auth-feedback" role="alert">
                This link is missing or invalid. <Link to="/forgot-password">Request a new reset link</Link>.
            </p>}
            {validLink && (
                <form className="auth-form" onSubmit={submit} aria-busy={pending}>
                    <p className="auth-intro">Use at least 12 characters.</p>
                    <PasswordField id="new-password" label="New password" autoComplete="new-password"
                        minLength={12} required value={password} onChange={(event) => setPassword(event.target.value)} />
                    <PasswordField id="confirm-password" label="Confirm new password" autoComplete="new-password"
                        minLength={12} required value={confirmation} onChange={(event) => setConfirmation(event.target.value)} />
                    {error && <p className="auth-feedback" role="alert">{error} <Link to="/forgot-password">Request a new link</Link>.</p>}
                    <button className="auth-submit" type="submit" disabled={pending}>
                        {pending ? 'Updating…' : 'Update password'}
                    </button>
                </form>
            )}
            <p className="auth-switch"><Link to="/login">Back to sign in</Link></p>
        </section>
    );
}
