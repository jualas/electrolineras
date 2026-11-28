import { fetchStationReliability } from '../api/reliability'
import type { StationReliabilityResponse } from '../api/types'

const LEVEL_META: Record<
  StationReliabilityResponse['level'],
  { label: string; className: string }
> = {
  high: { label: 'Alta fiabilidad', className: 'station-popup__verify-badge--high' },
  medium: { label: 'Precaución', className: 'station-popup__verify-badge--medium' },
  low: { label: 'No fiable · Evitar', className: 'station-popup__verify-badge--low' },
}

function renderReliabilityInto(target: HTMLElement, report: StationReliabilityResponse): void {
  target.replaceChildren()
  const meta = LEVEL_META[report.level]

  const head = document.createElement('div')
  head.className = 'station-popup__verify-head'

  const badge = document.createElement('span')
  badge.className = `station-popup__verify-badge ${meta.className}`
  badge.textContent = meta.label
  head.appendChild(badge)
  target.appendChild(head)

  const summary = document.createElement('p')
  summary.className = 'station-popup__verify-summary'
  summary.textContent = report.summary
  target.appendChild(summary)

  if (report.google_matched) {
    const parts: string[] = []
    if (report.google_available_count != null) {
      parts.push(
        `${report.google_available_count}/${report.google_total_connectors ?? '?'} libres`,
      )
    } else if (report.google_total_connectors != null) {
      parts.push(`${report.google_total_connectors} conectores`)
    }
    if (report.google_out_of_service_count != null && report.google_out_of_service_count > 0) {
      parts.push(`${report.google_out_of_service_count} averiado(s)`)
    }
    if (report.google_rating != null) {
      parts.push(`${report.google_rating.toFixed(1)}/5 (${report.google_rating_count ?? 0})`)
    }
    if (parts.length > 0) {
      const gLine = document.createElement('p')
      gLine.className = 'station-popup__verify-meta'
      gLine.textContent = `Google Places: ${parts.join(' · ')}`
      target.appendChild(gLine)
    }
  }

  if (report.isolated_area) {
    const iso = document.createElement('p')
    iso.className = 'station-popup__verify-warn'
    iso.textContent = `Zona aislada: sin otro cargador rápido en ${report.isolation_radius_km.toFixed(0)} km.`
    target.appendChild(iso)
  } else if (report.backup_station_km != null) {
    const backup = document.createElement('p')
    backup.className = 'station-popup__verify-meta'
    backup.textContent = `Plan B cercano: ${report.backup_station_label ?? 'alternativa'} a ${report.backup_station_km.toFixed(1)} km.`
    target.appendChild(backup)
  }

  if (report.google_maps_uri && report.google_maps_uri.startsWith('https://')) {
    const link = document.createElement('a')
    link.className = 'station-popup__verify-link'
    link.href = report.google_maps_uri
    link.target = '_blank'
    link.rel = 'noopener noreferrer'
    link.textContent = 'Ver reseñas en Google Maps ↗'
    target.appendChild(link)
  }
}

export function buildInteractiveStationPopupElement(html: string): HTMLDivElement {
  const wrapper = document.createElement('div')
  wrapper.innerHTML = html
  wireStationPopupVerify(wrapper)
  return wrapper
}

export function wireStationPopupVerify(root: HTMLElement): void {
  const button = root.querySelector<HTMLButtonElement>('[data-verify-station-id]')
  const resultBox = root.querySelector<HTMLElement>('.station-popup__verify-result')
  if (!button || !resultBox || button.dataset.wired === '1') {
    return
  }
  button.dataset.wired = '1'
  const stationId = button.dataset.verifyStationId?.trim()
  if (!stationId) {
    return
  }

  button.addEventListener('click', () => {
    if (button.disabled) {
      return
    }
    button.disabled = true
    button.textContent = 'Comprobando…'
    resultBox.replaceChildren()

    void fetchStationReliability(stationId, { verifyGoogle: true })
      .then((report) => {
        renderReliabilityInto(resultBox, report)
        button.textContent = 'Re-verificar Google'
      })
      .catch((err: unknown) => {
        const msg = document.createElement('p')
        msg.className = 'station-popup__verify-error'
        msg.textContent =
          err instanceof Error ? err.message : 'No se pudo verificar en vivo.'
        resultBox.replaceChildren(msg)
        button.textContent = 'Reintentar verificación'
      })
      .finally(() => {
        button.disabled = false
      })
  })
}
