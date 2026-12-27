import { useEffect, useRef, useState } from 'react';
import { LngLatBounds, Map as MapLibreMap, Marker, NavigationControl, Popup, setWorkerUrl } from 'maplibre-gl';
import workerUrl from 'maplibre-gl/dist/maplibre-gl-worker.mjs?url';
import 'maplibre-gl/dist/maplibre-gl.css';
import { formatTime } from './helpers.js';
import './locations.css';

// MapLibre looks for its worker next to its own code, but Vite moves that code and not the worker.
// Without the worker the map shows only a background colour: no roads, no labels.
setWorkerUrl(workerUrl);

const MAPTILER_KEY = import.meta.env.VITE_MAPTILER_KEY;
const STYLE_URL = `https://api.maptiler.com/maps/streets-v2/style.json?key=${encodeURIComponent(MAPTILER_KEY ?? '')}`;
const WORLD_VIEW = { center: [0, 20], zoom: 1.5 };
const SINGLE_LOCATION_ZOOM = 14;

function createMarkerElement(name) {
  const element = document.createElement('div');
  element.className = 'location-map__marker';
  element.textContent = (name?.trim()?.[0] ?? '?').toUpperCase();
  element.setAttribute('aria-label', name || 'Member');
  return element;
}

function createPinElement(name) {
  const element = document.createElement('div');
  element.className = 'location-map__pin';
  // MapLibre positions the outer element with transform, so the shape is rotated inside it
  const shape = document.createElement('div');
  shape.className = 'location-map__pin-shape';
  const label = document.createElement('span');
  label.textContent = (name?.trim()?.[0] ?? '?').toUpperCase();
  shape.append(label);
  element.append(shape);
  element.setAttribute('aria-label', `Pin from ${name || 'a member'}`);
  return element;
}

function createPinPopup({ name, createdAt, expiresAt }) {
  const content = document.createElement('div');
  const title = document.createElement('strong');
  title.textContent = `${name || 'Member'} · pin`;
  const times = document.createElement('span');
  times.className = 'location-map__popup-detail';
  times.textContent = `Pinned ${formatTime(createdAt)} · until ${formatTime(expiresAt)}`;
  content.append(title, times);
  return content;
}

const hasCoordinates = (p) => Number.isFinite(p.latitude) && Number.isFinite(p.longitude);

function fitToLocations(map, locations) {
  if (locations.length === 1) {
    map.easeTo({ center: [locations[0].longitude, locations[0].latitude], zoom: SINGLE_LOCATION_ZOOM });
    return;
  }
  const bounds = new LngLatBounds();
  locations.forEach((l) => bounds.extend([l.longitude, l.latitude]));
  map.fitBounds(bounds, { padding: 64, maxZoom: SINGLE_LOCATION_ZOOM });
}

export default function LocationMap({ locations = [], pins = [], emptyText = 'No one is sharing their location right now.' }) {
  const containerRef = useRef(null);
  const mapRef = useRef(null);
  const markersRef = useRef(new Map()); // userId -> { marker, popup, name }
  const pinMarkersRef = useRef([]);
  const shownRef = useRef('');
  const [styleFailed, setStyleFailed] = useState(false);

  useEffect(() => {
    if (!MAPTILER_KEY) return undefined;
    const map = new MapLibreMap({ container: containerRef.current, style: STYLE_URL, ...WORLD_VIEW });
    map.addControl(new NavigationControl({ showCompass: false }), 'top-right');
    map.on('error', (event) => {
      const status = event.error?.status;
      if (status === 401 || status === 403) setStyleFailed(true);
    });
    mapRef.current = map;
    const markers = markersRef.current;

    return () => {
      markers.forEach(({ marker }) => marker.remove());
      markers.clear();
      pinMarkersRef.current.forEach((marker) => marker.remove());
      pinMarkersRef.current = [];
      shownRef.current = '';
      map.remove();
      mapRef.current = null;
    };
  }, []);

  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    const markers = markersRef.current;
    const valid = locations.filter(hasCoordinates);
    const wanted = new Set(valid.map((l) => l.userId));

    markers.forEach(({ marker }, userId) => {
      if (!wanted.has(userId)) {
        marker.remove();
        markers.delete(userId);
      }
    });

    valid.forEach(({ userId, name, latitude, longitude }) => {
      const existing = markers.get(userId);
      if (existing && existing.name === name) {
        existing.marker.setLngLat([longitude, latitude]);
        return;
      }
      existing?.marker.remove();
      const popup = new Popup({ offset: 22, closeButton: false, className: 'location-map__popup' }).setText(name || 'Member');
      const marker = new Marker({ element: createMarkerElement(name) })
        .setLngLat([longitude, latitude])
        .setPopup(popup)
        .addTo(map);
      markers.set(userId, { marker, popup, name });
    });
  }, [locations]);

  // Pins rarely change, so they're simply redrawn
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    pinMarkersRef.current.forEach((marker) => marker.remove());
    pinMarkersRef.current = pins.filter(hasCoordinates).map((pin) =>
      new Marker({ element: createPinElement(pin.name), anchor: 'bottom' })
        .setLngLat([pin.longitude, pin.latitude])
        .setPopup(new Popup({ offset: 30, closeButton: false, className: 'location-map__popup' }).setDOMContent(createPinPopup(pin)))
        .addTo(map),
    );
  }, [pins]);

  // Reframe only when people or pins join or leave the map, not on every position update
  useEffect(() => {
    const map = mapRef.current;
    if (!map) return;
    const points = [...locations.filter(hasCoordinates), ...pins.filter(hasCoordinates)];
    const shown = [
      ...locations.filter(hasCoordinates).map((l) => `user:${l.userId}`),
      ...pins.filter(hasCoordinates).map((p) => `pin:${p.pinId}`),
    ].sort().join(',');
    if (shown === shownRef.current) return;
    shownRef.current = shown;
    if (points.length > 0) fitToLocations(map, points);
    else map.easeTo(WORLD_VIEW);
  }, [locations, pins]);

  if (!MAPTILER_KEY) {
    return (
      <p className="banner banner--info" role="status">
        The map needs a MapTiler key. Add VITE_MAPTILER_KEY to .env.local, then restart the dev server.
      </p>
    );
  }

  return (
    <div className="location-map">
      <div ref={containerRef} className="location-map__canvas" />
      {styleFailed && (
        <p className="banner banner--error location-map__notice" role="alert">
          MapTiler refused the map key. Check VITE_MAPTILER_KEY in .env.local.
        </p>
      )}
      {!styleFailed && emptyText && locations.length === 0 && pins.length === 0 && (
        <p className="location-map__empty" role="status">{emptyText}</p>
      )}
    </div>
  );
}
