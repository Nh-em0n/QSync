package com.qsync.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.qsync.app.databinding.ActivityLoginBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class LoginActivity : AppCompatActivity() {
    private lateinit var binding: ActivityLoginBinding
    private lateinit var prefs: Prefs

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityLoginBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = Prefs(this)

        binding.inputUsername.setText(prefs.username)

        binding.btnLogin.setOnClickListener {
            val username = binding.inputUsername.text?.toString()?.trim().orEmpty()
            val token = binding.inputToken.text?.toString()?.trim().orEmpty()
            if (username.isBlank() || token.isBlank()) {
                binding.textStatus.text = "Username and token are required."
                return@setOnClickListener
            }
            doLogin(username, token)
        }
    }

    private fun doLogin(username: String, token: String) {
        setLoading(true)
        binding.textStatus.text = ""
        lifecycleScope.launch {
            try {
                val user = withContext(Dispatchers.IO) {
                    GitHubClient(token).getUser()
                }
                val actualLogin = user.login.ifBlank { username }
                // Warn if username doesn't match, but allow (token is the real auth).
                if (username.isNotBlank() && actualLogin.isNotBlank() &&
                    !username.equals(actualLogin, ignoreCase = true)
                ) {
                    Toast.makeText(
                        this@LoginActivity,
                        "Token belongs to '$actualLogin' (using that account).",
                        Toast.LENGTH_LONG
                    ).show()
                }
                prefs.username = actualLogin
                prefs.token = token

                setLoading(false)
                startActivity(Intent(this@LoginActivity, RepoActivity::class.java))
                finish()
            } catch (e: Exception) {
                setLoading(false)
                binding.textStatus.text = e.message ?: "Login failed"
            }
        }
    }

    private fun setLoading(loading: Boolean) {
        binding.progress.visibility = if (loading) View.VISIBLE else View.GONE
        binding.btnLogin.isEnabled = !loading
        binding.inputUsername.isEnabled = !loading
        binding.inputToken.isEnabled = !loading
    }
}
