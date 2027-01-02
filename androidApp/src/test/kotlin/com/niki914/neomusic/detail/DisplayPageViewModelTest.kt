package com.niki914.neomusic.detail

import com.niki914.neomusic.domain.model.HomeBlock
import com.niki914.neomusic.domain.model.HomeCreative
import com.niki914.neomusic.domain.model.HomeElement
import com.niki914.neomusic.domain.model.HomeFeed
import com.niki914.neomusic.domain.model.HomeImage
import com.niki914.neomusic.domain.model.HomeResource
import com.niki914.neomusic.domain.model.HomeTextTitle
import com.niki914.neomusic.feature.home.HomeState
import com.niki914.neomusic.home.dataOrNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DisplayPageViewModelTest {

    private fun playlistBlock(code: String, title: String, id: Long) = HomeBlock(
        blockCode = code,
        uiElement = HomeElement(subTitle = HomeTextTitle(title)),
        creatives = listOf(
            HomeCreative(
                resources = listOf(
                    HomeResource(
                        resourceType = "list",
                        resourceId = id.toString(),
                        uiElement = HomeElement(
                            mainTitle = HomeTextTitle("歌单$id"),
                            subTitle = HomeTextTitle("作者$id"),
                            image = HomeImage("https://img/$id.jpg"),
                        ),
                    ),
                ),
            ),
        ),
    )

    @Test
    fun displayPageProjectsMatchingBlockByCode() = runTest {
        val homeState = MutableStateFlow(
            HomeState(
                restored = true,
                feed = HomeFeed(
                    blocks = listOf(playlistBlock("HOMEPAGE_BLOCK_PLAYLIST_RCMD", "推荐歌单", 21L)),
                ),
            ),
        )
        val viewModel = DisplayPageViewModel(
            homeStateFlow = homeState,
            pageKey = "HOMEPAGE_BLOCK_PLAYLIST_RCMD",
            titleHint = "",
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        val page = viewModel.state.value.page.dataOrNull
        assertNotNull(page)
        assertEquals("推荐歌单", page?.title)
        val list = page?.lists?.single()
        assertTrue(list is DisplayList.Collections)
        assertEquals(listOf(21L), (list as DisplayList.Collections).collections.map { it.id })
    }

    @Test
    fun displayPageProjectsChartsByAlias() = runTest {
        val homeState = MutableStateFlow(
            HomeState(
                restored = true,
                charts = playlistBlock("HOMEPAGE_BLOCK_TOPLIST", "排行榜", 31L),
            ),
        )
        val viewModel = DisplayPageViewModel(
            homeStateFlow = homeState,
            pageKey = "charts",
            titleHint = "排行榜",
            scope = CoroutineScope(UnconfinedTestDispatcher(testScheduler)),
        )

        val page = viewModel.state.value.page.dataOrNull
        assertNotNull(page)
        val list = page?.lists?.single()
        assertEquals(listOf(31L), (list as? DisplayList.Collections)?.collections?.map { it.id })
    }
}
