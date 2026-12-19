import { useQuery, useQueryClient } from '@tanstack/react-query'
import { createClient, type Session, type SupabaseClient } from '@supabase/supabase-js'
import { createContext, type ReactNode, useContext, useEffect, useRef, useState } from 'react'
import { Alert, Snackbar } from '@mui/material'
import { customerAuthReturn, consumeCustomerAuthReturn } from './customerAuthReturn'
import { isSameAuthenticatedSubject } from './customerSession'
import {
  clearStoredPlatformApiKey, fetchPlatformAuthSession, fetchCustomerAuthConfig, getStoredPlatformApiKey,
  linkCustomerSupabaseIdentity, loginToPlatform, logoutFromPlatform, logoutCustomerFromPlatform, setStoredPlatformApiKey,
  recoverCustomerAccount, fetchInstallation, type InstallationSummary,
  setPlatformAccessTokenProvider, type CustomerAuthConfig, type PlatformAuthSessionSummary,
} from '../api/platformApi'

type PlatformAuthContextValue = {
  apiKey: string
  session: PlatformAuthSessionSummary | null
  isLoading: boolean
  error: Error | null
  customerConfig: CustomerAuthConfig | null
  installation: InstallationSummary | null
  supabase: SupabaseClient | null
  supabaseSession: Session | null
  customerAuthLoading: boolean
  customerAuthError: Error | null
  signInWithPassword: (email: string, password: string) => Promise<void>
  signInCustomer: (email: string, password: string) => Promise<void>
  linkCustomer: () => Promise<void>
  recoverCustomer: (tokenHash: string, email: string) => Promise<void>
  setApiKey: (value: string) => void
  signOut: () => Promise<void>
  refreshSession: () => Promise<void>
}

const PlatformAuthContext = createContext<PlatformAuthContextValue | null>(null)
const modeKey = 'loomai-console-auth-mode'

export function PlatformAuthProvider({ children }: { children: ReactNode }) {
  const queryClient = useQueryClient()
  const [identity, setIdentity] = useState(() => ({ apiKey: getStoredPlatformApiKey(), generation: 0 }))
  const [supabase, setSupabase] = useState<SupabaseClient | null>(null)
  const [supabaseSession, setSupabaseSession] = useState<Session | null>(null)
  const [customerAuthLoading, setCustomerAuthLoading] = useState(true)
  const [configError, setConfigError] = useState<Error | null>(null)
  const [customerAuthError, setCustomerAuthError] = useState<Error | null>(null)
  const [signOutError, setSignOutError] = useState<string | null>(null)
  const transition = useRef(0)
  const authGeneration = useRef(0)
  const acceptedSupabaseSubject = useRef<string | null>(null)
  const { apiKey, generation } = identity
  const installation = useQuery({ queryKey: ['platform-installation'], queryFn: fetchInstallation, retry: false, staleTime: Infinity })
  const config = useQuery({ queryKey: ['customer-auth-config'], queryFn: fetchCustomerAuthConfig, retry: false, staleTime: Infinity,
    enabled: installation.isSuccess && installation.data.customerIdentityProvider !== 'LOCAL' })
  const customerConfig = useRef<CustomerAuthConfig | null>(null)
  if (config.data) customerConfig.current = config.data

  const replacePrincipal = (key: string, session: PlatformAuthSessionSummary | null) => {
    const nextGeneration = ++authGeneration.current
    queryClient.clear()
    if (installation.data) queryClient.setQueryData(['platform-installation'], installation.data)
    if (customerConfig.current) queryClient.setQueryData(['customer-auth-config'], customerConfig.current)
    if (session) queryClient.setQueryData(['platform-auth-session', key, nextGeneration], session)
    // A new query identity reconnects the observer even when the API key remains empty.
    setIdentity({ apiKey: key, generation: nextGeneration })
  }

  useEffect(() => {
    if (installation.isError) { setConfigError(new Error('Installation sign-in configuration is unavailable.')); setCustomerAuthLoading(false); return }
    if (!installation.data) return
    if (installation.data.customerIdentityProvider === 'LOCAL') {
      setPlatformAccessTokenProvider(null)
      setCustomerAuthLoading(false)
      return
    }
    const configured = config.data
    if (config.isError) { setConfigError(new Error('Customer sign-in configuration is unavailable.')); setCustomerAuthLoading(false); return }
    if (!configured) return
    if (!configured.enabled || !configured.projectUrl || !configured.publicKey) { setCustomerAuthLoading(false); return }
    let active = true
    if (window.location.pathname === '/auth/callback' && customerAuthReturn()?.purpose === 'link') {
      sessionStorage.setItem(modeKey, 'link')
    } else if (['/auth/callback', '/auth/recovery'].includes(window.location.pathname)
      && (new URLSearchParams(window.location.search).has('code') || new URLSearchParams(window.location.search).has('token_hash'))) {
      prepareCustomerIdentity(false)
    }
    const client = createClient(configured.projectUrl, configured.publicKey, { auth: {
      flowType: 'pkce', detectSessionInUrl: true, persistSession: true, autoRefreshToken: true,
      storageKey: 'loomai-console-supabase',
    } })
    setSupabase(client)
    const accept = (session: Session | null, initial = false) => {
      if (!active) return
      const subject = session?.user.id ?? null
      const sameSubject = isSameAuthenticatedSubject(acceptedSupabaseSubject.current, subject)
      acceptedSupabaseSubject.current = subject
      setSupabaseSession(session)
      const mode = sessionStorage.getItem(modeKey)
      if (mode !== 'staff' && mode !== 'link') {
        clearStoredPlatformApiKey()
        setPlatformAccessTokenProvider(session ? async () => {
          const { data, error } = await client.auth.getSession()
          if (error) throw error
          if (!data.session) throw new Error('Customer session expired. Please sign in again.')
          return data.session.access_token
        } : null)
        if (!initial) {
          if (sameSubject) void queryClient.invalidateQueries({ queryKey: ['platform-auth-session'] })
          else replacePrincipal('', null)
        }
      }
      setCustomerAuthLoading(false)
    }
    client.auth.getSession().then(({ data, error }) => {
      if (!active) return
      if (error) { setConfigError(error); setCustomerAuthError(error) }
      accept(data.session, true)
    }).catch(error => { if (active) { setConfigError(error); setCustomerAuthError(error); setCustomerAuthLoading(false) } })
    const { data } = client.auth.onAuthStateChange((event, session) => {
      // Never await another SDK operation inside the SDK's storage-lock callback.
      if (event !== 'INITIAL_SESSION') accept(session)
    })
    return () => { active = false; data.subscription.unsubscribe(); client.auth.stopAutoRefresh() }
  }, [installation.data, installation.isError, config.data, config.isError])

  const sessionQuery = useQuery({
    queryKey: ['platform-auth-session', apiKey, generation],
    queryFn: fetchPlatformAuthSession,
    enabled: !customerAuthLoading,
    retry: false,
  })

  const value: PlatformAuthContextValue = {
    apiKey,
    session: sessionQuery.data ?? null,
    isLoading: customerAuthLoading || sessionQuery.isLoading,
    error: configError ?? (sessionQuery.error instanceof Error ? sessionQuery.error : null),
    customerConfig: config.data ?? customerConfig.current, installation: installation.data ?? null,
    supabase, supabaseSession, customerAuthLoading, customerAuthError,
    signInWithPassword: async (email, password) => {
      const command = ++transition.current
      sessionStorage.setItem(modeKey, 'staff')
      setPlatformAccessTokenProvider(null)
      const session = await loginToPlatform({ email, password })
      if (command !== transition.current) return
      clearStoredPlatformApiKey()
      replacePrincipal('', session)
    },
    signInCustomer: async (email, password) => {
      if (installation.data?.customerIdentityProvider === 'LOCAL') {
        const command = ++transition.current
        sessionStorage.setItem(modeKey, 'customer')
        setPlatformAccessTokenProvider(null)
        const session = await loginToPlatform({ email, password })
        if (command !== transition.current) return
        clearStoredPlatformApiKey()
        replacePrincipal('', session)
        return
      }
      if (!supabase) throw new Error('Customer authentication is not configured.')
      ++transition.current
      sessionStorage.setItem(modeKey, 'customer')
      clearStoredPlatformApiKey()
      const { error } = await supabase.auth.signInWithPassword({ email, password })
      if (error) throw error
    },
    linkCustomer: async () => {
      if (!supabase) throw new Error('Customer authentication is not configured.')
      const { data, error } = await supabase.auth.getSession()
      if (error) throw error
      if (!data.session) throw new Error('Sign in to your verified Supabase identity first.')
      await linkCustomerSupabaseIdentity(data.session.access_token)
      await logoutFromPlatform()
      sessionStorage.setItem(modeKey, 'customer')
      clearStoredPlatformApiKey()
      setPlatformAccessTokenProvider(async () => {
        const result = await supabase.auth.getSession()
        if (result.error) throw result.error
        if (!result.data.session) throw new Error('Customer session expired.')
        return result.data.session.access_token
      })
      replacePrincipal('', null)
    },
    recoverCustomer: async (tokenHash, email) => {
      if (!supabase) throw new Error('Customer authentication is not configured.')
      const command = ++transition.current
      const recovered = await recoverCustomerAccount(tokenHash, email)
      if (command !== transition.current) throw new Error('Your account changed. Return to sign in.')
      await logoutFromPlatform()
      if (command !== transition.current) throw new Error('Your account changed. Return to sign in.')
      sessionStorage.setItem(modeKey, 'customer')
      clearStoredPlatformApiKey()
      consumeCustomerAuthReturn()
      const result = await supabase.auth.setSession({ access_token: recovered.accessToken, refresh_token: recovered.refreshToken })
      if (result.error) throw result.error
      if (!result.data.session || result.data.session.user.id !== recovered.userId) throw new Error('The recovered session could not be established. Return to sign in.')
    },
    setApiKey: (value) => {
      transition.current++
      sessionStorage.setItem(modeKey, 'staff')
      setStoredPlatformApiKey(value)
      replacePrincipal(getStoredPlatformApiKey(), null)
    },
    signOut: async () => {
      const command = ++transition.current
      setSignOutError(null)
      try {
        const customerIdentity = await supabase?.auth.getSession()
        if (customerIdentity?.error) throw customerIdentity.error
        if (command !== transition.current) return
        if (customerIdentity?.data.session) await logoutCustomerFromPlatform(customerIdentity.data.session.access_token)
        else if (sessionQuery.data?.authenticationMode === 'SUPABASE') await logoutFromPlatform('default')
        if (command !== transition.current) return
        await logoutFromPlatform()
      } catch {
        if (command === transition.current) setSignOutError('Sign-out could not be confirmed. Please try again before leaving this device.')
        return
      }
      if (command !== transition.current) return
      setPlatformAccessTokenProvider(null)
      clearStoredPlatformApiKey()
      const result = await supabase?.auth.signOut({ scope: 'local' })
      if (command !== transition.current) return
      if (result?.error) throw result.error
      sessionStorage.removeItem(modeKey)
      replacePrincipal('', null)
    },
    refreshSession: async () => {
      await queryClient.invalidateQueries({ queryKey: ['platform-auth-session', apiKey, generation], exact: true })
    },
  }

  return <PlatformAuthContext.Provider value={value}>{children}
    <Snackbar open={Boolean(signOutError)} anchorOrigin={{ vertical: 'bottom', horizontal: 'left' }} sx={{ mb: 8 }}>
      <Alert severity="error" onClose={() => setSignOutError(null)} sx={{ maxWidth: 420 }}>{signOutError}</Alert>
    </Snackbar>
  </PlatformAuthContext.Provider>
}

export function startCustomerIdentityLink() { sessionStorage.setItem(modeKey, 'link') }

export function prepareCustomerIdentity(linking: boolean) {
  sessionStorage.setItem(modeKey, linking ? 'link' : 'customer')
  if (!linking) clearStoredPlatformApiKey()
}

export function usePlatformAuth() {
  const context = useContext(PlatformAuthContext)
  if (!context) {
    throw new Error('usePlatformAuth must be used inside PlatformAuthProvider')
  }
  return context
}
