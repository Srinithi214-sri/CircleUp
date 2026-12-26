// Shared by live sharing and pins
const POSITION_ERRORS = {
  1: 'Location access is blocked. Allow it for this site in your browser settings, then try again.',
  2: 'Your location isn’t available right now. Check that location services are turned on.',
  3: 'Finding your location took too long. Try again.',
};
const NO_GEOLOCATION = 'This browser can’t share its location.';

export function getPosition() {
  return new Promise((resolve, reject) => {
    if (!navigator.geolocation) {
      reject(new Error(NO_GEOLOCATION));
      return;
    }
    navigator.geolocation.getCurrentPosition(
      ({ coords }) => resolve({ latitude: coords.latitude, longitude: coords.longitude }),
      reject,
      { enableHighAccuracy: true, timeout: 15_000, maximumAge: 5_000 },
    );
  });
}

export const positionMessage = (error) => POSITION_ERRORS[error?.code] ?? NO_GEOLOCATION;

export function formatTime(value) {
  const date = new Date(value);
  const sameDay = date.toDateString() === new Date().toDateString();
  return date.toLocaleString([], sameDay ? { hour: '2-digit', minute: '2-digit' } : { weekday: 'short', hour: '2-digit', minute: '2-digit' });
}
