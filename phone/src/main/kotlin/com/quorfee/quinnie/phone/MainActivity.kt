package com.quorfee.quinnie.phone

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import com.quorfee.quinnie.phone.forge.DefaultPhoneForgeFactory
import com.quorfee.quinnie.phone.profiles.ProfilesController
import com.quorfee.quinnie.phone.profiles.ProfilesScreen
import com.quorfee.quinnie.phone.storage.PhoneStorage
import com.quorfee.quinnie.phone.ui.theme.QuinniePhoneTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val profilesController: ProfilesController by lazy {
        val storage = PhoneStorage.create(applicationContext)
        ProfilesController(
            configStore = storage.configStore,
            secretStore = storage.secretStore,
            forgeFactory = DefaultPhoneForgeFactory,
        )
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            QuinniePhoneTheme {
                val state by profilesController.state.collectAsState()
                val scope = rememberCoroutineScope()

                LaunchedEffect(Unit) {
                    profilesController.load()
                }

                ProfilesScreen(
                    state = state,
                    onAddProfile = profilesController::openCreateEditor,
                    onEditProfile = profilesController::openEditEditor,
                    onVerifyProfile = { profileId ->
                        scope.launch { profilesController.verifyProfile(profileId) }
                    },
                    onDeleteProfile = { profileId ->
                        scope.launch { profilesController.deleteProfile(profileId) }
                    },
                    onDismissEditor = profilesController::dismissEditor,
                    onUpdateEditorName = profilesController::updateEditorName,
                    onUpdateEditorForge = profilesController::updateEditorForge,
                    onUpdateEditorToken = profilesController::updateEditorToken,
                    onSaveEditor = { verifyBeforeSave ->
                        scope.launch { profilesController.saveEditor(verifyBeforeSave) }
                    },
                    onDismissBanner = profilesController::clearBanner,
                )
            }
        }
    }
}
