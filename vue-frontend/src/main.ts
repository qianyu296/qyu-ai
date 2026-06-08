import { createPinia } from 'pinia'
import { createApp } from 'vue'
import App from './App.vue'
import i18n from './i18n'
import router from './router'
import 'highlight.js/styles/github.css'
import 'katex/dist/katex.min.css'
import './assets/styles/main.css'
import './assets/styles/markdown.css'

const app = createApp(App)

app.use(createPinia())
app.use(router)
app.use(i18n)
app.mount('#app')

const splash = document.getElementById('splash-screen')
splash?.remove()
document.documentElement.style.overflowY = ''
