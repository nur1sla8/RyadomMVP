package com.ryadom.app.ui.volunteer;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import com.ryadom.app.R;
import com.ryadom.app.databinding.ItemHelpRequestBinding;
import com.ryadom.app.model.HelpRequest;
import com.ryadom.app.ui.Ui;
import com.ryadom.app.util.Geo;
import com.ryadom.app.util.When;

import java.util.function.Consumer;

/** Открытые заявки. Адреса и телефона здесь нет: сервер откроет их тому, кто возьмёт заявку. */
final class HelpRequestAdapter extends ListAdapter<HelpRequest, HelpRequestAdapter.Holder> {

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemHelpRequestBinding b;

        Holder(ItemHelpRequestBinding b) {
            super(b.getRoot());
            this.b = b;
        }
    }

    private final Consumer<HelpRequest> onTake;
    /** Пока ответ не пришёл, вторую заявку взять нельзя. */
    private boolean taking;

    HelpRequestAdapter(Consumer<HelpRequest> onTake) {
        super(new DiffUtil.ItemCallback<HelpRequest>() {
            @Override
            public boolean areItemsTheSame(@NonNull HelpRequest a, @NonNull HelpRequest b) {
                return a.id.equals(b.id);
            }

            @Override
            public boolean areContentsTheSame(@NonNull HelpRequest a, @NonNull HelpRequest b) {
                return Double.compare(a.distanceM, b.distanceM) == 0 && a.locationTest == b.locationTest
                        && a.scheduledAt == b.scheduledAt && a.category.equals(b.category)
                        && a.description.equals(b.description) && a.requesterName.equals(b.requesterName);
            }
        });
        this.onTake = onTake;
    }

    void setTaking(boolean value) {
        if (taking == value) return;
        taking = value;
        notifyItemRangeChanged(0, getItemCount());
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        return new Holder(ItemHelpRequestBinding.inflate(LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder h, int position) {
        HelpRequest r = getItem(position);
        Context ctx = h.b.getRoot().getContext();
        boolean urgent = r.type == HelpRequest.Type.URGENT;
        h.b.when.setText(urgent ? ctx.getString(R.string.feed_urgent) : When.format(ctx, r.scheduledAt));
        h.b.when.setTextColor(ContextCompat.getColor(ctx, urgent ? R.color.alert : R.color.text_secondary));
        h.b.category.setText(Ui.titleOf(r));
        h.b.icon.setImageResource(Ui.iconOf(r));
        String person = Double.isNaN(r.distanceM) ? ctx.getString(R.string.feed_person_far, r.requesterName)
                : ctx.getString(R.string.feed_person, r.requesterName, Geo.formatDistance(r.distanceM));
        boolean test = r.locationTest && !Double.isNaN(r.distanceM);
        h.b.person.setText(test ? person + ctx.getString(R.string.distance_test_suffix) : person);
        h.b.description.setText(r.description);
        Ui.show(h.b.description, !r.description.isEmpty());
        h.b.btnTake.setEnabled(!taking);
        h.b.btnTake.setOnClickListener(v -> onTake.accept(r));
    }
}
