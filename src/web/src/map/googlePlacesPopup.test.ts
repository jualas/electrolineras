import { describe, expect, it } from 'vitest'

import { isGoogleChargerUnavailable } from './googlePlacesPopup'

describe('googlePlacesPopup', () => {
  it('detecta cargadores cerrados o totalmente averiados en Google Maps', () => {
    expect(
      isGoogleChargerUnavailable({
        place_id: 'p1',
        display_name: 'Cerrado',
        lat: 37.2,
        lon: -3.6,
        distance_m: 100,
        distance_km: 0.1,
        business_status: 'CLOSED_TEMPORARILY',
      }),
    ).toBe(true)

    expect(
      isGoogleChargerUnavailable({
        place_id: 'p2',
        display_name: 'Todo roto',
        lat: 37.2,
        lon: -3.6,
        distance_m: 100,
        distance_km: 0.1,
        business_status: 'OPERATIONAL',
        total_connectors: 2,
        out_of_service_count: 2,
      }),
    ).toBe(true)

    expect(
      isGoogleChargerUnavailable({
        place_id: 'p3',
        display_name: 'Operativo',
        lat: 37.2,
        lon: -3.6,
        distance_m: 100,
        distance_km: 0.1,
        business_status: 'OPERATIONAL',
        total_connectors: 4,
        available_count: 3,
        out_of_service_count: 1,
      }),
    ).toBe(false)
  })
})
