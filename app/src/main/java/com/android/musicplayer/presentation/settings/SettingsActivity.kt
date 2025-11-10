package com.android.musicplayer.presentation.settings

import android.app.AlertDialog
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Observer
import androidx.recyclerview.widget.LinearLayoutManager
import com.android.musicplayer.R
import com.android.musicplayer.data.model.MusicFolder
import com.android.musicplayer.databinding.ActivitySettingsBinding
import com.android.musicplayer.databinding.ItemFolderSettingsBinding
import com.android.musicplayer.domain.repository.FolderRepository
import org.koin.android.ext.android.inject
import java.io.File

class SettingsActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySettingsBinding
    private lateinit var adapter: FolderListAdapter
    private val folderRepository: FolderRepository by inject()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySettingsBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        setupRecyclerView()
        setupFAB()

        loadFolders()
    }

    private fun setupRecyclerView() {
        adapter = FolderListAdapter { folder ->
            showDeleteConfirmDialog(folder)
        }
        binding.foldersRecyclerView.layoutManager = LinearLayoutManager(this)
        binding.foldersRecyclerView.adapter = adapter
    }

    private fun setupFAB() {
        binding.fabAddFolder.setOnClickListener {
            showAddFolderDialog()
        }
    }

    private fun loadFolders() {
        adapter.folders = folderRepository.getAllFolders()
    }

    private fun showAddFolderDialog() {
        val input = EditText(this)
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
        input.hint = getString(R.string.folder_path)

        AlertDialog.Builder(this)
            .setTitle(R.string.add_folder)
            .setView(input)
            .setPositiveButton(R.string.yes) { _, _ ->
                val path = input.text.toString().trim()
                if (path.isNotEmpty()) {
                    addFolder(path)
                } else {
                    Toast.makeText(this, "Please enter a valid path", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun addFolder(path: String) {
        val folderFile = File(path)
        if (!folderFile.exists() || !folderFile.isDirectory) {
            Toast.makeText(this, "Folder does not exist or is not a directory", Toast.LENGTH_SHORT)
                .show()
            return
        }

        val folderName = folderFile.name
        val folder = MusicFolder(
            path = path,
            name = folderName,
            songCount = 0
        )

        folderRepository.insertFolder(folder)
        loadFolders()
        Toast.makeText(this, "Folder added successfully", Toast.LENGTH_SHORT).show()
    }

    private fun showDeleteConfirmDialog(folder: MusicFolder) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_folder)
            .setMessage(R.string.confirm_delete_folder)
            .setPositiveButton(R.string.yes) { _, _ ->
                deleteFolder(folder)
            }
            .setNegativeButton(R.string.no, null)
            .show()
    }

    private fun deleteFolder(folder: MusicFolder) {
        folderRepository.deleteFolder(folder)
        loadFolders()
        Toast.makeText(this, "Folder deleted", Toast.LENGTH_SHORT).show()
    }

    override fun onSupportNavigateUp(): Boolean {
        onBackPressed()
        return true
    }

    inner class FolderListAdapter(private val onDeleteClick: (MusicFolder) -> Unit) :
        androidx.recyclerview.widget.RecyclerView.Adapter<FolderListAdapter.FolderViewHolder>() {

        var folders: List<MusicFolder> = emptyList()
            set(value) {
                field = value
                notifyDataSetChanged()
            }

        override fun onCreateViewHolder(
            parent: android.view.ViewGroup,
            viewType: Int
        ): FolderViewHolder {
            val binding = ItemFolderSettingsBinding.inflate(
                android.view.LayoutInflater.from(parent.context),
                parent,
                false
            )
            return FolderViewHolder(binding)
        }

        override fun onBindViewHolder(holder: FolderViewHolder, position: Int) {
            holder.bind(folders[position])
        }

        override fun getItemCount(): Int = folders.size

        inner class FolderViewHolder(private val binding: ItemFolderSettingsBinding) :
            androidx.recyclerview.widget.RecyclerView.ViewHolder(binding.root) {

            fun bind(folder: MusicFolder) {
                binding.folderName.text = folder.name
                binding.folderPath.text = folder.path

                binding.folderDelete.setOnClickListener {
                    onDeleteClick(folder)
                }
            }
        }
    }
}

