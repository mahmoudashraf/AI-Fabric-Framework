import { Alert, Button, Stack, TextField } from '@mui/material'
import { type FormEvent, useState } from 'react'
import { usePlatformAuth } from './PlatformAuthProvider'

export function LocalIdentityForm() {
  const auth = usePlatformAuth()
  const [email, setEmail] = useState('')
  const [password, setPassword] = useState('')
  const [busy, setBusy] = useState(false)
  const [error, setError] = useState<string | null>(null)
  const submit = async (event: FormEvent) => {
    event.preventDefault()
    setBusy(true)
    setError(null)
    try {
      await auth.signInCustomer(email.trim(), password)
      setPassword('')
    } catch (failure) {
      setError(failure instanceof Error ? failure.message : 'Sign-in failed.')
    } finally {
      setBusy(false)
    }
  }
  return <Stack component="form" spacing={2} onSubmit={submit}>
    {error && <Alert severity="error">{error}</Alert>}
    <TextField required autoComplete="username" type="email" label="Email" value={email} disabled={busy} onChange={event => setEmail(event.target.value)} />
    <TextField required autoComplete="current-password" type="password" label="Password" value={password} disabled={busy} onChange={event => setPassword(event.target.value)} />
    <Button type="submit" variant="contained" disabled={busy || !email.trim() || !password}>{busy ? 'Signing in...' : 'Sign in'}</Button>
  </Stack>
}
