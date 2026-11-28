import { describe, expect, it } from 'vitest'

import {
  formatDynamicAge,
  formatDynamicStatusLabel,
  isInactiveStatus,
} from './dynamicDisplay'
import { stationPopupHtml } from '../map/stationLayers'

describe('dynamicDisplay & stationPopupHtml', () => {
  it('clasifica correctamente estados inactivos y etiquetas', () => {
    expect(isInactiveStatus('OUTOFORDER')).toBe(true)
    expect(isInactiveStatus('INOPERATIVE')).toBe(true)
    expect(isInactiveStatus('REMOVED')).toBe(true)
    expect(isInactiveStatus('AVAILABLE')).toBe(false)
    expect(isInactiveStatus(null)).toBe(false)

    expect(formatDynamicStatusLabel('REMOVED')).toBe('Fuera de servicio')
    expect(formatDynamicStatusLabel('AVAILABLE')).toBe('Disponible')
  })

  it('formatea antigüedad de telemetría REVE y marca datos antiguos (>60 min)', () => {
    const now = Date.parse('2026-11-28T20:00:00Z')
    expect(formatDynamicAge('2026-11-28T19:52:00Z', now)).toEqual({
      label: 'hace 8 min',
      stale: false,
    })
    expect(formatDynamicAge('2026-11-28T18:00:00Z', now)).toEqual({
      label: 'hace 2 h',
      stale: true,
    })
  })

  it('incluye aviso de sin confirmación en vivo y botón de verificar Google en el popup', () => {
    const htmlUnknown = stationPopupHtml({
      id: 'es-demo-1',
      site_name: 'Sierra Norte',
      operator: 'Demo',
      max_power_kw: 100,
      connector_count: 1,
    })
    expect(htmlUnknown).toContain('Sin confirmación en vivo')
    expect(htmlUnknown).toContain('data-verify-station-id="es-demo-1"')
    expect(htmlUnknown).toContain('Verificar Google + Plan B')

    const htmlBroken = stationPopupHtml({
      id: 'es-demo-2',
      site_name: 'Poste Averiado',
      operator: 'Demo',
      max_power_kw: 150,
      connector_count: 2,
      dynamic_status: 'OUTOFORDER',
    })
    expect(htmlBroken).toContain('Fuera de servicio')
    expect(htmlBroken).toContain('No acudir si apuras batería')
  })
})
