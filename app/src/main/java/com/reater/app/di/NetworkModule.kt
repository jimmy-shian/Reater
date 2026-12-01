package com.reater.app.di

import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Singleton

/**
 * 全 App 共用基礎 OkHttpClient 供應模組（共享單一 ConnectionPool 與 Dispatcher）。
 *
 * - Hilt 注入類別請直接注入 `OkHttpClient`，如需客製 timeout 或 redirect 設定，
 *   請呼叫 `baseClient.newBuilder()...build()`。
 * - 非 Hilt 管理的 object / 工具層（如 StudioAnnouncementClient、MediaExportManager、測試）
 *   可透過 `NetworkModule.baseClient` 取得同一個基礎實例再 `.newBuilder()`。
 */
@Module
@InstallIn(SingletonComponent::class)
object NetworkModule {

    val baseClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    @Provides
    @Singleton
    fun provideOkHttpClient(): OkHttpClient = baseClient
}
