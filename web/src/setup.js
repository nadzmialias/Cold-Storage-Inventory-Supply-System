import { createClient, isAuthSessionMissingError } from '@supabase/supabase-js';
import './setup.css';

const fragment = new URLSearchParams(location.hash.slice(1));
if (location.hash || location.search) {
  history.replaceState(null, '', location.pathname);
}

const title = document.querySelector('#title');
const status = document.querySelector('#status');
const form = document.querySelector('#password-form');
const password = document.querySelector('#password');
const confirmation = document.querySelector('#confirmation');
const showPasswords = document.querySelector('#show-passwords');
const errorMessage = document.querySelector('#error');
const submit = form.querySelector('button');

const invalidInvite = 'This invitation link is invalid, expired, or already used. Ask your CSISS administrator for a fresh invitation.';

function showUnavailable(message) {
  title.textContent = 'Password setup unavailable';
  status.textContent = message;
  form.reset();
  form.hidden = true;
}

showPasswords.addEventListener('change', () => {
  password.type = confirmation.type = showPasswords.checked ? 'text' : 'password';
});

async function startSetup() {
  const accessToken = fragment.get('access_token');
  const refreshToken = fragment.get('refresh_token');
  if (fragment.get('type') !== 'invite' || !accessToken || !refreshToken || fragment.has('error')) {
    showUnavailable(invalidInvite);
    return;
  }

  const supabase = createClient(
    import.meta.env.VITE_SUPABASE_URL,
    import.meta.env.VITE_SUPABASE_PUBLISHABLE_KEY,
    { auth: { persistSession: false, detectSessionInUrl: false, autoRefreshToken: false } },
  );

  const { data, error } = await supabase.auth.setSession({
    access_token: accessToken,
    refresh_token: refreshToken,
  });
  if (error || !data.user?.email) {
    showUnavailable(invalidInvite);
    return;
  }

  const email = data.user.email;
  status.textContent = `Create a password for ${email}. Use at least 8 characters.`;
  form.hidden = false;

  form.addEventListener('submit', async (event) => {
    event.preventDefault();
    if (submit.disabled) return;
    errorMessage.hidden = true;

    if (password.value !== confirmation.value) {
      errorMessage.textContent = 'Passwords do not match.';
      errorMessage.hidden = false;
      confirmation.focus();
      return;
    }

    submit.disabled = true;
    submit.textContent = 'Saving…';
    try {
      const { error: updateError } = await supabase.auth.updateUser({ password: password.value });
      if (updateError) {
        if (isAuthSessionMissingError(updateError) || ['session_expired', 'bad_jwt'].includes(updateError.code)) {
          showUnavailable(invalidInvite);
          return;
        }
        errorMessage.textContent = updateError.code === 'weak_password'
          ? 'Choose a stronger password and try again.'
          : 'We could not save your password. Try again.';
        errorMessage.hidden = false;
        return;
      }

      form.reset();
      form.hidden = true;
      title.textContent = 'Password saved';
      status.textContent = `Open the CSISS app and sign in with ${email} and your new password.`;
      await Promise.allSettled([supabase.auth.signOut({ scope: 'local' })]);
    } catch {
      errorMessage.textContent = 'We could not save your password. Check your connection and try again.';
      errorMessage.hidden = false;
    } finally {
      submit.disabled = false;
      submit.textContent = 'Save password';
    }
  });
}

startSetup().catch(() => {
  showUnavailable('We could not open password setup. Reopen the invitation to try again.');
});
