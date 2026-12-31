import { createApp } from 'vue';
import ModelViewerApp from './ModelViewerApp.vue';
import '../style.css';
import { initializeApp } from '@/utils/initApp';

// Initialize app with runtime config before mounting
initializeApp().then(() => {
  const app = createApp(ModelViewerApp);
  app.mount('#app');
});
