package fengmi.hardware;

import android.os.IBinder;
import android.os.Parcel;
import android.os.Parcelable;

/** 峰米把系统服务的 binder 装在游标里递出来，拆包要一个同名同结构的类，所以包名和类名都不能改 */
public final class BinderCursor {
    private BinderCursor() { }

    public static final class BinderParcelable implements Parcelable {
        public final IBinder binder;

        BinderParcelable(IBinder b) { binder = b; }

        @Override public int describeContents() { return 0; }

        @Override public void writeToParcel(Parcel p, int flags) { p.writeStrongBinder(binder); }

        public static final Creator<BinderParcelable> CREATOR = new Creator<BinderParcelable>() {
            @Override public BinderParcelable createFromParcel(Parcel p) { return new BinderParcelable(p.readStrongBinder()); }
            @Override public BinderParcelable[] newArray(int n) { return new BinderParcelable[n]; }
        };
    }
}
