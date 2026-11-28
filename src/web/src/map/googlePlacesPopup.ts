import type { GooglePlacesChargerItem } from '../api/types'
import { navigationPopupHtml } from '../navigation/externalMaps'

export function isGoogleChargerUnavailable(item: GooglePlacesChargerItem): boolean {
  const status = (item.business_status ?? '').toUpperCase()
  if (status === 'CLOSED_TEMPORARILY' || status === 'CLOSED_PERMANENTLY') {
    return true
  }
  if (
    item.out_of_service_count != null &&
    item.total_connectors != null &&
    item.total_connectors > 0 &&
    item.out_of_service_count >= item.total_connectors
  ) {
    return true
  }
  return false
}

export function buildGoogleChargerPopupElement(item: GooglePlacesChargerItem): HTMLDivElement {
  const root = document.createElement('div')
  root.className = 'station-popup'

  const sourceBadge = document.createElement('span')
  sourceBadge.className = 'station-popup__google-badge'
  sourceBadge.textContent = 'Google Maps (extra)'
  root.appendChild(sourceBadge)

  const title = document.createElement('p')
  title.className = 'station-popup__title'
  title.textContent = item.display_name
  root.appendChild(title)

  const metaParts: string[] = []
  if (item.max_charge_rate_kw != null) {
    metaParts.push(`${Math.round(item.max_charge_rate_kw)} kW`)
  }
  if (item.total_connectors != null) {
    metaParts.push(
      `${item.total_connectors} conector${item.total_connectors === 1 ? '' : 'es'}`,
    )
  }
  if (metaParts.length > 0) {
    const meta = document.createElement('p')
    meta.className = 'station-popup__meta'
    const strong = document.createElement('strong')
    strong.textContent = metaParts.join(' · ')
    meta.appendChild(strong)
    root.appendChild(meta)
  }

  const statusParts: string[] = []
  const unavailable = isGoogleChargerUnavailable(item)
  if (unavailable) {
    statusParts.push('Fuera de servicio / cerrado en Google')
  } else if (item.available_count != null) {
    statusParts.push(
      `${item.available_count}/${item.total_connectors ?? '?'} libres en vivo`,
    )
  } else {
    statusParts.push('Operativo en Google (sin conteo libre)')
  }
  if (item.out_of_service_count != null && item.out_of_service_count > 0 && !unavailable) {
    statusParts.push(`${item.out_of_service_count} averiado(s)`)
  }
  if (item.rating != null) {
    statusParts.push(`${item.rating.toFixed(1)}/5 (${item.user_rating_count ?? 0})`)
  }

  const dyn = document.createElement('p')
  dyn.className = 'station-popup__dynamic'
  const pill = document.createElement('span')
  pill.className = unavailable
    ? 'station-popup__status station-popup__status--outoforder'
    : item.available_count != null && item.available_count > 0
      ? 'station-popup__status station-popup__status--available'
      : 'station-popup__status station-popup__status--unknown'
  pill.textContent = statusParts[0]
  dyn.appendChild(pill)
  if (statusParts.length > 1) {
    const extraMeta = document.createElement('span')
    extraMeta.className = 'station-popup__age'
    extraMeta.textContent = `· ${statusParts.slice(1).join(' · ')}`
    dyn.appendChild(extraMeta)
  }
  root.appendChild(dyn)

  if (item.address) {
    const addr = document.createElement('p')
    addr.className = 'station-popup__address'
    addr.textContent = item.address
    root.appendChild(addr)
  }

  if (item.google_maps_uri && item.google_maps_uri.startsWith('https://')) {
    const link = document.createElement('a')
    link.className = 'station-popup__verify-link'
    link.href = item.google_maps_uri
    link.target = '_blank'
    link.rel = 'noopener noreferrer'
    link.textContent = 'Ver reseñas en Google Maps ↗'
    root.appendChild(link)
  }

  const navContainer = document.createElement('div')
  navContainer.innerHTML = navigationPopupHtml(item.lat, item.lon)
  root.appendChild(navContainer)

  return root
}
