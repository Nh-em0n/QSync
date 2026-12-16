package com.qsync.app

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.qsync.app.databinding.ActivityRepoBinding
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class RepoActivity : AppCompatActivity() {
    private lateinit var binding: ActivityRepoBinding
    private lateinit var prefs: Prefs
    private val repos = mutableListOf<GitHubRepo>()
    private var selectedRepo: GitHubRepo? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityRepoBinding.inflate(layoutInflater)
        setContentView(binding.root)
        prefs = Prefs(this)

        if (!prefs.isLoggedIn()) {
            goToLogin()
            return
        }

        binding.textUser.text = "Signed in as ${prefs.username}"
        binding.inputRepoName.setText("qsync-backup")

        binding.listRepos.setOnItemClickListener { _, _, position, _ ->
            selectedRepo = repos.getOrNull(position)
            binding.textStatus.text = selectedRepo?.let { "Selected: ${it.full_name}" } ?: ""
        }

        binding.btnCreateRepo.setOnClickListener {
            val name = binding.inputRepoName.text?.toString()?.trim().orEmpty()
            if (name.isBlank()) {
                binding.textStatus.text = "Enter a repository name."
                return@setOnClickListener
            }
            createRepo(name, binding.checkPrivate.isChecked)
        }

        binding.btnUseRepo.setOnClickListener {
            val repo = selectedRepo
            if (repo == null) {
                binding.textStatus.text = "Select a repository from the list."
                return@setOnClickListener
            }
            useRepo(repo)
        }

        loadRepos()
    }

    private fun loadRepos() {
        setLoading(true)
        lifecycleScope.launch {
            try {
                val list = withContext(Dispatchers.IO) {
                    GitHubClient(prefs.token).listRepos()
                }
                repos.clear()
                repos.addAll(list)
                val names = repos.map {
                    val priv = if (it.private) "private" else "public"
                    "${it.full_name} ($priv)"
                }
                binding.listRepos.adapter = ArrayAdapter(
                    this@RepoActivity,
                    android.R.layout.simple_list_item_single_choice,
                    names
                )
                binding.textStatus.text = if (repos.isEmpty()) "No repositories found. Create one above." else ""
                setLoading(false)
            } catch (e: Exception) {
                setLoading(false)
                binding.textStatus.text = e.message ?: "Failed to load repos"
            }
        }
    }

    private fun createRepo(name: String, isPrivate: Boolean) {
        setLoading(true)
        lifecycleScope.launch {
            try {
                val repo = withContext(Dispatchers.IO) {
                    GitHubClient(prefs.token).createRepo(name, isPrivate)
                }
                prefs.repoName = repo.name
                prefs.repoOwner = repo.owner?.login?.ifBlank { prefs.username } ?: prefs.username
                prefs.branch = repo.default_branch.ifBlank { "main" }
                Toast.makeText(this@RepoActivity, "Repo created: ${repo.full_name}", Toast.LENGTH_SHORT).show()
                setLoading(false)
                goToMain()
            } catch (e: Exception) {
                setLoading(false)
                binding.textStatus.text = e.message ?: "Failed to create repo"
            }
        }
    }

    private fun useRepo(repo: GitHubRepo) {
        prefs.repoName = repo.name
        prefs.repoOwner = repo.owner?.login?.ifBlank { prefs.username } ?: prefs.username
        prefs.branch = repo.default_branch.ifBlank { "main" }
        Toast.makeText(this, "Using ${repo.full_name}", Toast.LENGTH_SHORT).show()
        goToMain()
    }

    private fun setLoading(loading: Boolean) {
        binding.progress.visibility = if (loading) View.VISIBLE else View.GONE
        binding.btnCreateRepo.isEnabled = !loading
        binding.btnUseRepo.isEnabled = !loading
    }

    private fun goToMain() {
        startActivity(Intent(this, MainActivity::class.java))
        finish()
    }

    private fun goToLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
        finish()
    }
}
