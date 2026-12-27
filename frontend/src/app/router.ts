import { createRouter, createWebHistory } from 'vue-router'
import { useAuthStore } from '@/features/auth/store'

export const router = createRouter({
  history: createWebHistory(),
  routes: [
    { path: '/login', component: () => import('@/features/auth/views/LoginView.vue') },
    { path: '/register', component: () => import('@/features/auth/views/RegisterView.vue') },
    {
      path: '/',
      component: () => import('./layouts/MainLayout.vue'),
      meta: { requiresAuth: true },
      children: [
        { path: '', component: () => import('@/features/account/views/DashboardView.vue') },
        { path: 'accounts/open', component: () => import('@/features/account/views/OpenAccountView.vue') },
        { path: 'history/:accountId', component: () => import('@/features/account/views/HistoryView.vue') },
        { path: 'notifications', component: () => import('@/features/notification/views/NotificationsView.vue') },
        { path: 'transfer', component: () => import('@/features/transfer/views/TransferScreen.vue') },
        { path: 'interbank/:ref', component: () => import('@/features/interbank/views/InterbankOrderView.vue') },
      ],
    },
  ],
})

// Mặc định chặn: route nào không phải /login, /register đều cần đăng nhập. Server vẫn là nơi quyết định quyền.
router.beforeEach((to) => {
  const auth = useAuthStore()
  if (to.meta.requiresAuth && !auth.isAuthenticated) return '/login'
})
