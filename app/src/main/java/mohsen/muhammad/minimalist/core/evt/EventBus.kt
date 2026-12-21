package mohsen.muhammad.minimalist.core.evt

import android.os.Looper
import mohsen.muhammad.minimalist.core.Moirai
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Created by muhammad.mohsen on 2/10/2019.
 * Inspired by the EventBus library, this is designed to send messages to the app components (service/UI/notification)
 * that need to be updated when various events occur
 *
 * Events are always delivered on the main thread: synchronously when sent from the main thread, posted otherwise.
 */
object EventBus {

	private val subscribers = CopyOnWriteArrayList<WeakReference<Subscriber>>()

	fun subscribe(subscriber: Subscriber) {
		if (subscribers.any { it.get() === subscriber }) return // already in
		subscribers.add(WeakReference(subscriber))
	}
	fun unsubscribe(subscriber: Subscriber) {
		subscribers.removeAll { ref -> ref.get().let { it == null || it === subscriber } } // also drops the ones that are gone
	}

	fun send(data: EventData) {
		if (Looper.myLooper() != Looper.getMainLooper()) {
			Moirai.MAIN.post { send(data) }
			return
		}

		subscribers.forEach { sub -> sub.get()?.receive(data) }
	}

	interface Subscriber {
		fun receive(data: EventData)
	}

	// event args base class
	abstract class EventData
}
