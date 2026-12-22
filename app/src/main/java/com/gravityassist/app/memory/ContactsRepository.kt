package com.gravityassist.app.memory

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Phone
import android.provider.ContactsContract.Data
import androidx.core.content.ContextCompat

/** Reads phone contacts on demand. Nothing is cached, so edits in the Contacts app apply right away. */
class ContactsRepository(private val context: Context) {

    fun hasPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.READ_CONTACTS
    ) == PackageManager.PERMISSION_GRANTED

    fun loadAll(): List<PhoneContact> {
        val nicknames = loadNicknames()
        val names = linkedMapOf<String, String>()
        val numbers = mutableMapOf<String, MutableList<ContactNumber>>()

        context.contentResolver.query(
            Phone.CONTENT_URI,
            arrayOf(Phone.CONTACT_ID, Phone.DISPLAY_NAME, Phone.NUMBER, Phone.TYPE, Phone.IS_SUPER_PRIMARY),
            null,
            null,
            Phone.DISPLAY_NAME
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val name = c.getString(1)?.trim().orEmpty()
                val number = c.getString(2)?.trim().orEmpty()
                if (name.isEmpty() || number.isEmpty()) continue
                names[id] = name
                val list = numbers.getOrPut(id) { mutableListOf() }
                // The same number often appears once per linked account.
                if (list.none { digits(it.number) == digits(number) }) {
                    list.add(ContactNumber(number, typeName(c.getInt(3)), c.getInt(4) != 0))
                }
            }
        }

        return names.map { (id, name) ->
            PhoneContact(id, name, numbers[id].orEmpty(), nicknames[id].orEmpty())
        }
    }

    private fun loadNicknames(): Map<String, List<String>> {
        val result = mutableMapOf<String, MutableList<String>>()
        context.contentResolver.query(
            Data.CONTENT_URI,
            arrayOf(Data.CONTACT_ID, Nickname.NAME),
            "${Data.MIMETYPE} = ?",
            arrayOf(Nickname.CONTENT_ITEM_TYPE),
            null
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getString(0) ?: continue
                val nickname = c.getString(1)?.trim().orEmpty()
                if (nickname.isNotEmpty()) result.getOrPut(id) { mutableListOf() }.add(nickname)
            }
        }
        return result
    }

    private fun digits(number: String) = number.filter { it.isDigit() || it == '+' }

    private fun typeName(type: Int): String = when (type) {
        Phone.TYPE_MOBILE -> "mobile"
        Phone.TYPE_HOME -> "home"
        Phone.TYPE_WORK -> "work"
        else -> "other"
    }
}
