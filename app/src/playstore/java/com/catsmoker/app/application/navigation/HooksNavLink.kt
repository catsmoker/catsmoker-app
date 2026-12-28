package com.catsmoker.app.application.navigation

/**
 * Play variant: there are no memory hooks and no Spoofing & Hooks destination.
 *
 * Same FQN/function as the full variant; an empty string means "no link", so shared screens hide
 * the cross-link instead of navigating to a destination this variant does not have.
 */
fun memoryHooksRoute(): String = ""
