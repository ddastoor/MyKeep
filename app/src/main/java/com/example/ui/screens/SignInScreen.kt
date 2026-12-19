package com.example.ui.screens

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.remote.DriveSyncStatus

/**
 * First-launch screen: sign in with Google (Google shows its account picker so the user chooses
 * which account MyKeep uses), or carry on without an account.
 */
@Composable
fun SignInScreen(
    syncStatus: DriveSyncStatus,
    onSignIn: (Activity, (IntentSenderRequest) -> Unit) -> Unit,
    onSignInResult: (Activity, android.content.Intent?) -> Unit,
    onSkip: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val activity = LocalContext.current as? Activity
    // The button stays disabled only while Google's sign-in screen is open.
    var waitingForGoogle by remember { mutableStateOf(false) }

    val signInLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        waitingForGoogle = false
        if (activity != null) onSignInResult(activity, result.data)
    }

    Surface(modifier = modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 28.dp, vertical = 32.dp)
                .testTag("sign_in_screen"),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Image(
                painter = painterResource(R.drawable.ic_mykeep_launcher_art_1797627015971),
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(96.dp)
                    .clip(RoundedCornerShape(24.dp)),
            )
            Spacer(Modifier.height(24.dp))
            Text(
                "Welcome to MyKeep",
                style = MaterialTheme.typography.headlineMedium,
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(12.dp))
            Text(
                "Sign in with your Google account to keep your notes backed up privately in your " +
                    "Google Drive and synced across your devices.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp),
            )
            Spacer(Modifier.height(32.dp))

            Button(
                onClick = {
                    if (activity != null) {
                        onSignIn(activity) { request ->
                            waitingForGoogle = true
                            signInLauncher.launch(request)
                        }
                    }
                },
                enabled = !waitingForGoogle && syncStatus !is DriveSyncStatus.Syncing,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 420.dp)
                    .height(52.dp)
                    .testTag("google_sign_in_button"),
            ) {
                if (syncStatus is DriveSyncStatus.Syncing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Icon(Icons.Default.AccountCircle, contentDescription = null, modifier = Modifier.size(20.dp))
                }
                Spacer(Modifier.width(10.dp))
                Text("Sign in with Google")
            }

            val problem = when (syncStatus) {
                is DriveSyncStatus.SetupRequired ->
                    "Google sign-in isn't set up for this build of MyKeep yet. You can use MyKeep " +
                        "without an account and sign in later from Settings."
                is DriveSyncStatus.Error -> syncStatus.message
                else -> null
            }
            if (problem != null) {
                Spacer(Modifier.height(12.dp))
                Text(
                    problem,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .widthIn(max = 420.dp)
                        .testTag("sign_in_error"),
                )
            }

            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onSkip, modifier = Modifier.testTag("skip_sign_in_button")) {
                Text("Use without an account")
            }
            Spacer(Modifier.height(8.dp))
            Text(
                "Notes are always kept on this phone. MyKeep only sees files it creates in your Drive.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(max = 420.dp),
            )
        }
    }
}
