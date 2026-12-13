package com.android.musicplayer.di

import com.android.musicplayer.data.source.local.AppDatabase
import com.android.musicplayer.di.module.AppModule
import com.android.musicplayer.domain.repository.FolderRepository
import com.android.musicplayer.domain.usecase.GetSongsUseCase
import org.junit.Assert.assertNotNull
import org.junit.Test
import org.koin.dsl.koinApplication
import org.koin.dsl.module
import org.mockito.Mockito.mock

class KoinModuleTest {
    @Test
    fun testCoreModule() {
        val app = koinApplication {
            modules(AppModule, module { single { mock(AppDatabase::class.java) } })
        }
        try {
            assertNotNull(app.koin.get<GetSongsUseCase>())
            assertNotNull(app.koin.get<FolderRepository>())
        } finally {
            app.close()
        }
    }
}
