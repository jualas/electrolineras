const INACTIVE_STATUSES = new Set(['OUTOFORDER', 'INOPERATIVE', 'REMOVED', 'OUTOFSERVICE'])

export function isInactiveStatus(status: string | null | undefined): boolean {
  if (!status) {
    return false
  }
  return INACTIVE_STATUSES.has(status.trim().toUpperCase())
}

export function formatDynamicStatusLabel(status: string): string {
  switch (status.trim().toUpperCase()) {
    case 'AVAILABLE':
      return 'Disponible'
    case 'CHARGING':
      return 'Cargando'
    case 'RESERVED':
      return 'Reservado'
    case 'OUTOFORDER':
    case 'INOPERATIVE':
    case 'REMOVED':
    case 'OUTOFSERVICE':
      return 'Fuera de servicio'
    default:
      return status
  }
}

export function dynamicStatusClassName(status: string, prefix = 'station-dynamic'): string {
  const normalized = status.trim().toLowerCase()
  return `${prefix}__status--${normalized}`
}

export function formatDynamicAge(
  updatedAt: string | null | undefined,
  nowMs: number = Date.now(),
): { label: string; stale: boolean } | null {
  if (!updatedAt) {
    return null
  }
  const parsed = Date.parse(updatedAt)
  if (Number.isNaN(parsed)) {
    return null
  }
  const diffMin = Math.max(0, Math.round((nowMs - parsed) / 60_000))
  const stale = diffMin > 60
  if (diffMin < 1) {
    return { label: 'ahora mismo', stale: false }
  }
  if (diffMin < 60) {
    return { label: `hace ${diffMin} min`, stale: false }
  }
  const hours = Math.round(diffMin / 60)
  if (hours < 24) {
    return { label: `hace ${hours} h`, stale }
  }
  const days = Math.round(hours / 24)
  return { label: `hace ${days} d`, stale: true }
}

export function hasDynamicInfo(
  status: string | null | undefined,
  priceEurKwh: number | null | undefined,
): boolean {
  return Boolean(status) || (priceEurKwh != null && !Number.isNaN(priceEurKwh))
}
