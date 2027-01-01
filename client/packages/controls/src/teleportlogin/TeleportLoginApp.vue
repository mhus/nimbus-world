<template>
  <!-- Looks like the loading screen of the client, which comes next and shows the splash screen of the world -->
  <div v-if="status === 'loading'" class="teleport-loading">
    <div class="teleport-spinner"></div>
    <div>{{ loadingMessage }}</div>
  </div>

  <div v-else class="min-h-screen flex flex-col items-center justify-center bg-base-200">
    <div class="card bg-base-100 shadow-xl w-full max-w-md">
      <div class="card-body items-center text-center">
        <!-- Error State -->
        <div class="space-y-4">
          <svg class="w-16 h-16 text-error" fill="none" stroke="currentColor" viewBox="0 0 24 24">
            <path stroke-linecap="round" stroke-linejoin="round" stroke-width="2" d="M12 8v4m0 4h.01M21 12a9 9 0 11-18 0 9 9 0 0118 0z" />
          </svg>
          <h2 class="card-title text-error">Teleportation Failed</h2>
          <p class="text-base-content/70">{{ errorMessage }}</p>
          <div class="card-actions">
            <button class="btn btn-primary" @click="retry">Retry</button>
            <a href="/" class="btn btn-ghost">Go Home</a>
          </div>
        </div>
      </div>
    </div>
  </div>
</template>

<script setup lang="ts">
import { ref, onMounted } from 'vue';
import { apiService } from '@/services/ApiService';

// State
const status = ref<'loading' | 'error'>('loading');
const loadingMessage = ref('Preparing teleportation...');
const errorMessage = ref('');

/**
 * Response from /control/public/teleport-login
 */
interface TeleportLoginResponse {
  accessToken: string;
  accessUrls: string[];
  jumpUrl: string;
  sessionId: string;
  playerId: string;
}

/**
 * Perform teleportation login
 */
async function performTeleportLogin() {
  status.value = 'loading';
  loadingMessage.value = 'Checking teleportation target...';

  try {
    // Call teleport-login endpoint
    const apiUrl = apiService.getBaseUrl();
    const response = await fetch(`${apiUrl}/control/public/teleport-login`, {
      method: 'POST',
      credentials: 'include',
      headers: {
        'Content-Type': 'application/json',
      },
    });

    if (!response.ok) {
      const errorData = await response.json().catch(() => ({ error: response.statusText }));
      throw new Error(errorData.error || `HTTP ${response.status}: ${response.statusText}`);
    }

    const data: TeleportLoginResponse = await response.json();

    // Authorize with cookie URLs
    loadingMessage.value = 'Authorizing access...';
    if (data.accessUrls && data.accessUrls.length > 0) {
      await authorize(data.accessUrls, data.accessToken);
    }

    loadingMessage.value = 'Entering new world...';
    window.location.href = data.jumpUrl;

  } catch (err) {
    status.value = 'error';
    errorMessage.value = err instanceof Error ? err.message : 'Unknown error occurred';
    console.error('[TeleportLogin] Teleportation failed:', err);
  }
}

/**
 * Authorize with access URLs.
 * Calls each URL with the access token to set session cookies.
 */
async function authorize(urls: string[], token: string) {
  const promises = urls.map(async (url) => {
    const authorizeUrl = `${url}?token=${encodeURIComponent(token)}`;
    try {
      const response = await fetch(authorizeUrl, {
        method: 'GET',
        credentials: 'include',
      });

      if (!response.ok) {
        console.warn(`Authorization failed for ${url}:`, response.statusText);
      }
    } catch (err) {
      console.warn(`Authorization request failed for ${url}:`, err);
    }
  });

  await Promise.all(promises);
}

/**
 * Retry teleportation
 */
function retry() {
  performTeleportLogin();
}

/**
 * On mounted, start teleportation
 */
onMounted(() => {
  performTeleportLogin();
});
</script>

<style scoped>
.teleport-loading {
  position: fixed;
  inset: 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  gap: 20px;
  background: #1a1a1a;
  color: #fff;
}
.teleport-spinner {
  width: 50px;
  height: 50px;
  border: 4px solid rgba(255, 255, 255, 0.1);
  border-top-color: #fff;
  border-radius: 50%;
  animation: teleport-spin 1s linear infinite;
}
@keyframes teleport-spin {
  to { transform: rotate(360deg); }
}
</style>
