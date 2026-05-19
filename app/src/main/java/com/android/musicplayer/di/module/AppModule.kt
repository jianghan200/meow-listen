package com.android.musicplayer.di.module

import com.android.musicplayer.domain.repository.PlaylistRepository
import com.android.musicplayer.domain.usecase.DeleteSongUseCase
import com.android.musicplayer.domain.usecase.GetSongsUseCase
import com.android.musicplayer.domain.usecase.SaveSongDataUseCase
import com.android.musicplayer.presentation.album.AlbumViewModel
import com.android.musicplayer.presentation.artist.ArtistViewModel
import com.android.musicplayer.presentation.genre.GenreViewModel
import com.android.musicplayer.presentation.main.MainViewModel
import com.android.musicplayer.presentation.playlist.PlaylistViewModel
import org.koin.androidx.viewmodel.dsl.viewModel
import org.koin.dsl.module

val AppModule = module {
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
    single { createGetSongsUseCase(get()) }
    single { createDeleteSongUseCase(get()) }
    single { createSaveSongDataUseCase(get()) }
    single { createPlaylistRepository(get()) }
    single { createFolderRepository(get()) }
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
