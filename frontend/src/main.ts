import { createApp } from 'vue';
import App from './App.vue';
import router from './router';
import './styles.css';
import './workspace.css';

import {installSessionTransport} from './session';
installSessionTransport();
createApp(App).use(router).mount('#app');
