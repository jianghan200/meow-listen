package com.android.musicplayer.di.module

import com.android.musicplayer.BuildConfig
import com.android.musicplayer.presentation.tv.TvHomeLibrary
import com.android.musicplayer.data.repository.CloudMusicRepositoryImpl
import com.android.musicplayer.data.repository.FolderProfileRepositoryImpl
import com.android.musicplayer.data.source.remote.baidu.BaiduAccountManager
import com.android.musicplayer.data.source.remote.baidu.BaiduBackendClient
import com.android.musicplayer.data.source.remote.baidu.BaiduBackendGateway
import com.android.musicplayer.data.source.remote.baidu.BaiduCloudApiClient
import com.android.musicplayer.data.source.remote.baidu.BaiduXpanService
import com.android.musicplayer.data.source.remote.baidu.SecureSecretStore
import com.android.musicplayer.data.source.remote.baidu.SecureStore
import com.android.musicplayer.download.CloudDownloadEnvironment
import com.android.musicplayer.download.CloudDownloadManager
import com.android.musicplayer.download.DownloadNetworkGate
import com.android.musicplayer.download.DownloadServiceLauncher
import com.android.musicplayer.download.CloudDownloadStorage
import com.android.musicplayer.domain.repository.CloudMusicRepository
import com.android.musicplayer.domain.repository.FolderProfileRepository
import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.DeleteSongUseCase
import com.android.musicplayer.domain.usecase.GetSongsUseCase
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import com.android.musicplayer.presentation.album.AlbumViewModel
import com.android.musicplayer.presentation.artist.ArtistViewModel
import com.android.musicplayer.presentation.cloud.CloudViewModel
import com.android.musicplayer.presentation.tv.TvCloudBindViewModel
import com.android.musicplayer.presentation.genre.GenreViewModel
import com.android.musicplayer.presentation.main.MainViewModel
import com.android.musicplayer.presentation.playlist.PlaylistViewModel
import com.android.musicplayer.utils.AppPreferences
import org.koin.android.ext.koin.androidContext
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module

val AppModule = module {
    single { TvHomeLibrary(get()) }
    viewModel {
        PlaylistViewModel(
            saveSongDataUseCase = get(),
            getSongsUseCase = get(),
            deleteSongUseCase = get()
        )
    }
    viewModel {
        MainViewModel(
            getSongsUseCase = get(),
            deleteSongUseCase = get(),
            playlistRepository = get(),
            folderRepository = get(),
            listeningStatsRepository = get()
        )
    }
    viewModel {
        ArtistViewModel(
            playlistRepository = get()
        )
    }
    viewModel {
        AlbumViewModel(
            playlistRepository = get()
        )
    }
    viewModel {
        GenreViewModel(
            playlistRepository = get()
        )
    }
    viewModel {
        CloudViewModel(
            appContext = androidContext(),
            accountManager = get(),
            repository = get(),
            downloadDao = get(),
            downloadManager = get(),
            downloadStorage = get(),
            folderProfileRepository = get()
        )
    }
    viewModel {
        TvCloudBindViewModel(accountManager = get())
    }
    single { createGetSongsUseCase(get()) }
    single { createDeleteSongUseCase(get()) }
    single { createSaveSongDataUseCase(get()) }
    single { createPlaylistRepository(get()) }
    single { createFolderRepository(get()) }
    single<FolderProfileRepository> { FolderProfileRepositoryImpl(get()) }

    // 百度网盘：客户端只持有 Token Broker 地址，不包含 AppKey/SecretKey/refresh_token。
    single { BaiduBackendClient.defaultHttpClient() }
    single<SecureSecretStore> { SecureStore(androidContext()) }
    single<BaiduBackendGateway> {
        BaiduBackendClient(
            httpClient = get(),
            rawBaseUrl = BuildConfig.BAIDU_BACKEND_BASE_URL,
            allowCleartext = BuildConfig.DEBUG
        )
    }
    single { BaiduAccountManager(get(), get()) }
    single<BaiduXpanService> { BaiduCloudApiClient(get()) }
    single<CloudMusicRepository> { CloudMusicRepositoryImpl(get(), get(), fileHttpClient = get()) }
    single { CloudDownloadStorage(androidContext()) }
    single<DownloadNetworkGate> { CloudDownloadEnvironment.networkGate(androidContext()) }
    single<DownloadServiceLauncher> { CloudDownloadEnvironment.serviceLauncher(androidContext()) }
    single {
        CloudDownloadManager(
            dao = get(),
            storage = get(),
            repository = get(),
            httpClient = get(),
            networkGate = get(),
            serviceLauncher = get(),
            songDao = get(),
            autoAddToLibrary = { AppPreferences.isCloudAutoAddToLibrary(androidContext()) }
        )
    }
}

fun createSaveSongDataUseCase(
    playlistRepository: PlaylistRepository
): SaveSongDataUseCase {
    return SaveSongDataUseCase(playlistRepository)
}

fun createDeleteSongUseCase(
    playlistRepository: PlaylistRepository
): DeleteSongUseCase {
    return DeleteSongUseCase(playlistRepository)
}

fun createGetSongsUseCase(
    playlistRepository: PlaylistRepository
): GetSongsUseCase {
    return GetSongsUseCase(playlistRepository)
}

fun createFolderRepository(
    appDatabase: com.android.musicplayer.data.source.local.AppDatabase
): com.android.musicplayer.domain.repository.FolderRepository {
    return com.android.musicplayer.data.repository.FolderRepositoryImp(appDatabase)
}
