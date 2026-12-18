package com.catsmoker.app.integrations.ads

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * Hilt module binding InAppReviewManager to its Full variant implementation.
 */
@Module
@InstallIn(SingletonComponent::class)
abstract class PlayReviewModule {

    @Binds
    abstract fun bindInAppReviewManager(impl: PlayReviewManager): InAppReviewManager
}