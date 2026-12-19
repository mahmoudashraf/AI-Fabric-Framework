// Independent operator entry when the normal API or the old server is unavailable.
import { createRoot } from 'react-dom/client'
import { Box, CssBaseline, ThemeProvider, Typography } from '@mui/material'
import { createConsoleTheme } from '../src/theme/consoleTheme'
import { BrainRebuildAction, type RebuildApi } from '../src/brain/BrainRebuildAction'

const token = sessionStorage.getItem('operator')
sessionStorage.removeItem('operator')
async function call(action: string, operationId?: string) {
  const response = await fetch('/recovery', { method: 'POST',
    headers: { 'Content-Type': 'application/json', Authorization: 'Bearer ' + token },
    body: JSON.stringify({action, operationId}) })
  if (!response.ok) throw new Error('Check staging access, worker capacity and the approved release before retrying.')
  return response.json()
}
const api: RebuildApi = {
  preview: () => call('preview'),
  start: plan => call('start', plan.operationId),
  status: async job => {
    const result = await call('status')
    if (result.operationId !== job.operationId) throw new Error('Recovery changed')
    return result
  },
}
createRoot(document.getElementById('root')!).render(<ThemeProvider theme={createConsoleTheme('light')}>
  <CssBaseline />
  <Box component="main" sx={{maxWidth: 800, mx: 'auto', p: 3}}>
    <Typography color="text.secondary" variant="body2">LoomAI Console / Staging / Recovery</Typography>
    <Typography variant="h5" sx={{ my: 2 }}>LoomAI support staging</Typography>
    <BrainRebuildAction name="LoomAI support staging" api={api} />
  </Box>
</ThemeProvider>)
