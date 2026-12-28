package com.catsmoker.app.integrations.ads

import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** Full-distribution binding for the no-op in-app review manager. */
@Module
@InstallIn(SingletonComponent::class)
abstract class FullReviewModule {
    @Binds
    abstract fun bindInAppReviewManager(impl: NoOpInAppReviewManager): InAppReviewManager
}
