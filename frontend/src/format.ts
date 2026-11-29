export function formatCurrency(value: number | string | null | undefined) {
  return new Intl.NumberFormat('en-IN', { style: 'currency', currency: 'INR', maximumFractionDigits: 2 }).format(Number(value || 0))
}

export function formatDate(value?: string | null) {
  if (!value) return '—'
  return new Intl.DateTimeFormat('en-IN', { day: '2-digit', month: 'short', year: 'numeric' }).format(new Date(value))
}

export function formatDays(value?: number | null) {
  if (value == null || !Number.isFinite(value)) return '—'
  if (value === 0) return 'Today'
  return `${value} ${value === 1 ? 'day' : 'days'}`
}