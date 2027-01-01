/**
 * Splash screen of the world, it covers the loading of chunks until the player stands in the world
 */

import type { AppContext } from '../AppContext';

/** Without a picture the loading is seen. */
export function showWorldSplashScreen(appContext: AppContext): void {
  const image = splashScreenEnabled() ? appContext.worldInfo?.splashScreen : undefined;
  if (image) {
    appContext.services.notification?.showSplashScreen(image);
  }
}

/** The sound comes later than the picture, it needs the audio service. */
export function playWorldSplashScreenAudio(appContext: AppContext): void {
  const { splashScreen, splashScreenAudio } = appContext.worldInfo ?? {};
  if (splashScreenEnabled() && splashScreen && splashScreenAudio) {
    appContext.services.notification?.playSplashScreenAudio(splashScreenAudio);
  }
}

function splashScreenEnabled(): boolean {
  return import.meta.env.VITE_SHOW_SPLASH_SCREEN !== 'false';
}
