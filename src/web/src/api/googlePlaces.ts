import { fetchApi } from './client'
import type { GooglePlacesAreaResponse } from './types'

export type GooglePlacesAreaQuery = {
  lat: number
  lon: number
  radiusM?: number
  minKw?: number
  onlyMissingLocal?: boolean
  excludeClosed?: boolean
  limit?: number
}

export async function fetchGooglePlacesInArea(
  query: GooglePlacesAreaQuery,
  init?: RequestInit,
): Promise<GooglePlacesAreaResponse> {
  const params = new URLSearchParams({
    lat: query.lat.toFixed(5),
    lon: query.lon.toFixed(5),
  })
  if (query.radiusM !== undefined) {
    params.set('radius_m', String(Math.round(query.radiusM)))
  }
  if (query.minKw !== undefined && query.minKw > 0) {
    params.set('min_kw', String(query.minKw))
  }
  if (query.onlyMissingLocal !== undefined) {
    params.set('only_missing_local', query.onlyMissingLocal ? 'true' : 'false')
  }
  if (query.excludeClosed !== undefined) {
    params.set('exclude_closed', query.excludeClosed ? 'true' : 'false')
  }
  if (query.limit !== undefined) {
    params.set('limit', String(query.limit))
  }
  return fetchApi<GooglePlacesAreaResponse>(`/api/v1/stations/google-places?${params.toString()}`, init)
}
